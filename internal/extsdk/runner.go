package extsdk

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"os/signal"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

// RuntimeInfo contains session metadata delivered by Core in hello_ack.
type RuntimeInfo struct {
	Development bool
	DataDir     string
}

// Handler defines callbacks implemented by an out-of-process extension.
type Handler interface {
	// Start initializes watchers and background tasks after Core accepts hello.
	Start(ctx context.Context, host *HostClient, info RuntimeInfo) error
	// HandleAction executes a declared allowlisted action.
	HandleAction(ctx context.Context, action, macroID string, params json.RawMessage) (string, error)
	// SyncState pushes current state to Core (if deviceID != "", targeted to that device).
	SyncState(ctx context.Context, deviceID string)
	// Close releases resources on shutdown.
	Close()
}

// HostClient allows an extension to push state and call allowlisted Core host services.
type HostClient struct {
	fc       *FrameConn
	pending  map[string]chan HostRespPayload
	pendMu   sync.Mutex
	reqSeq   atomic.Uint64
	closedCh chan struct{}
}

func newHostClient(fc *FrameConn) *HostClient {
	return &HostClient{
		fc:       fc,
		pending:  make(map[string]chan HostRespPayload),
		closedCh: make(chan struct{}),
	}
}

// PushState sends a state update (broadcast when deviceID == "", targeted otherwise).
func (c *HostClient) PushState(stateType, deviceID string, payload any) error {
	raw, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("marshal state payload: %w", err)
	}
	return c.fc.WriteEnvelope(MsgStatePush, StatePushPayload{
		StateType: stateType,
		DeviceID:  deviceID,
		Payload:   raw,
	})
}

// SetVariables pushes declared live variable values to Core for Android Dynamic Macro Tiles.
func (c *HostClient) SetVariables(deviceID string, vars map[string]any, clearKeys ...string) error {
	return c.fc.WriteEnvelope(MsgVarUpdate, VarUpdatePayload{
		DeviceID:  deviceID,
		Variables: vars,
		Clear:     clearKeys,
	})
}

// CallHost invokes an allowlisted read-only Core host service (declared in manifest.host_services).
func (c *HostClient) CallHost(ctx context.Context, method string, params any) (json.RawMessage, error) {
	var rawParams json.RawMessage
	if params != nil {
		data, err := json.Marshal(params)
		if err != nil {
			return nil, fmt.Errorf("marshal host call params: %w", err)
		}
		rawParams = data
	}
	reqID := fmt.Sprintf("hc-%d", c.reqSeq.Add(1))
	respCh := make(chan HostRespPayload, 1)

	c.pendMu.Lock()
	c.pending[reqID] = respCh
	c.pendMu.Unlock()

	defer func() {
		c.pendMu.Lock()
		delete(c.pending, reqID)
		c.pendMu.Unlock()
	}()

	if err := c.fc.WriteEnvelope(MsgHostCall, HostCallPayload{
		ReqID:  reqID,
		Method: method,
		Params: rawParams,
	}); err != nil {
		return nil, err
	}

	select {
	case resp := <-respCh:
		if !resp.Success {
			return nil, errors.New(resp.Error)
		}
		return resp.Result, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-c.closedCh:
		return nil, errors.New("host ipc closed")
	}
}

func (c *HostClient) deliverHostResp(resp HostRespPayload) {
	c.pendMu.Lock()
	ch, ok := c.pending[resp.ReqID]
	c.pendMu.Unlock()
	if ok {
		select {
		case ch <- resp:
		default:
		}
	}
}

func (c *HostClient) closeAllPending() {
	select {
	case <-c.closedCh:
	default:
		close(c.closedCh)
	}
}

// Serve connects to Core using AEXDECK_EXT_SOCKET and AEXDECK_EXT_TOKEN and runs until shutdown.
func Serve(id, version string, handler Handler) error {
	sockPath := os.Getenv(EnvSocketPath)
	token := os.Getenv(EnvAuthToken)
	// Strip IPC credentials from process environment immediately so child processes
	// (browsers, ddcutil, gsettings, sdptool, etc.) never inherit the 256-bit auth token.
	_ = os.Unsetenv(EnvSocketPath)
	_ = os.Unsetenv(EnvAuthToken)
	if sockPath == "" || token == "" {
		return fmt.Errorf("%s and %s environment variables are required", EnvSocketPath, EnvAuthToken)
	}

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()
	return ServeWithConfig(ctx, sockPath, token, id, version, handler)
}

const (
	maxConcurrentCmds  = 16
	maxConcurrentSyncs = 4
)

// ServeWithConfig connects to sockPath, authenticates with token, and serves handler until ctx/shutdown/EOF.
func ServeWithConfig(ctx context.Context, sockPath, token, id, version string, handler Handler) error {
	if handler == nil {
		return errors.New("extension handler is nil")
	}
	dialer := net.Dialer{Timeout: 5 * time.Second}
	conn, err := dialer.DialContext(ctx, "unix", sockPath)
	if err != nil {
		return fmt.Errorf("dial host ipc %s: %w", sockPath, err)
	}
	fc := NewFrameConn(conn, PreAuthMaxFrameBytes)
	defer func() { _ = fc.Close() }()

	if err := fc.WriteEnvelope(MsgHello, HelloPayload{
		APIVersion: APIVersion,
		ID:         id,
		Version:    version,
		Token:      token,
	}); err != nil {
		return fmt.Errorf("write hello: %w", err)
	}

	_ = fc.SetReadDeadline(time.Now().Add(5 * time.Second))
	ackEnv, err := fc.ReadEnvelope()
	if err != nil {
		return fmt.Errorf("read hello_ack: %w", err)
	}
	if ackEnv.Type != MsgHelloAck {
		return fmt.Errorf("expected %s, got %s", MsgHelloAck, ackEnv.Type)
	}
	var ack HelloAckPayload
	if err := json.Unmarshal(ackEnv.Payload, &ack); err != nil {
		return fmt.Errorf("decode hello_ack: %w", err)
	}
	if !ack.OK {
		return fmt.Errorf("host rejected extension hello: %s", ack.Error)
	}
	_ = fc.SetReadDeadline(time.Time{})
	fc.SetMaxBytes(MaxFrameBytes)

	runCtx, cancelRun := context.WithCancel(ctx)
	hostClient := newHostClient(fc)
	readyCh := make(chan struct{})
	cmdSem := make(chan struct{}, maxConcurrentCmds)
	syncSem := make(chan struct{}, maxConcurrentSyncs)

	var wg sync.WaitGroup
	readDone := make(chan struct{})
	readErrCh := make(chan error, 1)

	// Start the IPC reader before handler.Start so extensions calling HostClient.CallHost
	// during Start() receive MsgHostResp without deadlocking.
	go func() {
		defer close(readDone)
		for {
			env, rErr := fc.ReadEnvelope()
			if rErr != nil {
				readErrCh <- rErr
				return
			}
			switch env.Type {
			case MsgShutdown:
				cancelRun()
				readErrCh <- nil
				return

			case MsgHostResp:
				var resp HostRespPayload
				if json.Unmarshal(env.Payload, &resp) == nil {
					hostClient.deliverHostResp(resp)
				}

			case MsgSyncState:
				var req SyncStatePayload
				_ = json.Unmarshal(env.Payload, &req)
				select {
				case syncSem <- struct{}{}:
					wg.Add(1)
					go func(deviceID string) {
						defer func() {
							if r := recover(); r != nil {
								_ = r
							}
							<-syncSem
							wg.Done()
						}()
						select {
						case <-readyCh:
						case <-runCtx.Done():
							return
						}
						syncCtx, cancel := context.WithTimeout(runCtx, 5*time.Second)
						defer cancel()
						handler.SyncState(syncCtx, deviceID)
					}(req.DeviceID)
				default:
				}

			case MsgCmdReq:
				var req CmdReqPayload
				if err := json.Unmarshal(env.Payload, &req); err != nil {
					continue
				}
				select {
				case cmdSem <- struct{}{}:
					wg.Add(1)
					go func(r CmdReqPayload) {
						defer func() {
							if rec := recover(); rec != nil {
								_ = fc.WriteEnvelope(MsgCmdResp, CmdRespPayload{
									ReqID:   r.ReqID,
									Success: false,
									Error:   "internal extension panic",
								})
							}
							<-cmdSem
							wg.Done()
						}()
						select {
						case <-readyCh:
						case <-runCtx.Done():
							_ = fc.WriteEnvelope(MsgCmdResp, CmdRespPayload{
								ReqID:   r.ReqID,
								Success: false,
								Error:   "extension shutting down",
							})
							return
						}
						timeout := 15 * time.Second
						if r.TimeoutMs > 0 && r.TimeoutMs <= 60_000 {
							timeout = time.Duration(r.TimeoutMs) * time.Millisecond
						}
						cmdCtx, cancel := context.WithTimeout(runCtx, timeout)
						defer cancel()
						out, cmdErr := handler.HandleAction(cmdCtx, r.Action, r.MacroID, r.Params)
						resp := CmdRespPayload{ReqID: r.ReqID, Success: cmdErr == nil, Output: out}
						if cmdErr != nil {
							resp.Error = cmdErr.Error()
						}
						_ = fc.WriteEnvelope(MsgCmdResp, resp)
					}(req)
				default:
					_ = fc.WriteEnvelope(MsgCmdResp, CmdRespPayload{
						ReqID:   req.ReqID,
						Success: false,
						Error:   "extension command concurrency limit reached",
					})
				}
			}
		}
	}()

	closeWatchDone := make(chan struct{})
	go func() {
		defer close(closeWatchDone)
		<-runCtx.Done()
		_ = fc.Close()
	}()

	if err := handler.Start(runCtx, hostClient, RuntimeInfo{
		Development: ack.Development,
		DataDir:     ack.DataDir,
	}); err != nil {
		cancelRun()
		hostClient.closeAllPending()
		_ = fc.Close()
		<-readDone
		<-closeWatchDone
		wg.Wait()
		return fmt.Errorf("start extension %s: %w", id, err)
	}
	close(readyCh)

	// LIFO teardown order guarantees: cancelRun -> closeAllPending -> fc.Close -> readDone/closeWatchDone -> wg.Wait -> handler.Close.
	defer handler.Close()
	defer wg.Wait()
	defer func() {
		<-closeWatchDone
		<-readDone
	}()
	defer func() { _ = fc.Close() }()
	defer hostClient.closeAllPending()
	defer cancelRun()

	readErr := <-readErrCh
	if readErr == nil || runCtx.Err() != nil {
		return nil
	}
	return readErr
}
