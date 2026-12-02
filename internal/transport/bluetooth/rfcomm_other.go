//go:build !linux

package bluetooth

import (
	"fmt"
	"ubuntu-control-panel/internal/transport"
)

func listenRFCOMM(channel int) (transport.Listener, error) {
	return nil, fmt.Errorf("RFCOMM is supported only on Linux/BlueZ")
}
