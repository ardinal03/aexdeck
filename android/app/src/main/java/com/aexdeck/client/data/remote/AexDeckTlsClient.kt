package com.aexdeck.client.data.remote

import android.annotation.SuppressLint
import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.network.NetworkMonitor
import com.aexdeck.client.data.protocol.FrameCodec
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AudioAppStream
import com.aexdeck.client.domain.model.AudioSink
import com.aexdeck.client.domain.model.AudioSource
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.BatteryDevice
import com.aexdeck.client.domain.model.BatteryPowerState
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.BatteryWarningLevel
import com.aexdeck.client.domain.model.BlueZBatteryHint
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.DiskMountUsage
import com.aexdeck.client.domain.model.DisplayInfo
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.FanReading
import com.aexdeck.client.domain.model.FanState
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MediaPlaybackStatus
import com.aexdeck.client.domain.model.MediaPlayerSummary
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.NightLightState
import com.aexdeck.client.domain.model.PowerActionsCapabilities
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.SystemResourcesState
import com.aexdeck.client.domain.model.ThermalSensor
import com.aexdeck.client.domain.model.ThermalState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.model.WindowsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.abs

@Singleton
class AexDeckTlsClient internal constructor(
  private val identityManager: Ed25519IdentityManager,
) {
  @Volatile private var networkMonitor: NetworkMonitor? = null

  @Inject
  constructor(
    identityManager: Ed25519IdentityManager,
    networkMonitor: NetworkMonitor,
  ) : this(identityManager) {
    this.networkMonitor = networkMonitor
  }
  private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
  val state: StateFlow<ConnectionState> = _state.asStateFlow()

  private val _lastDisconnectReason = MutableStateFlow<String?>(null)
  val lastDisconnectReason: StateFlow<String?> = _lastDisconnectReason.asStateFlow()

  private val _volumeState = MutableStateFlow(VolumeState())
  val volumeState: StateFlow<VolumeState> = _volumeState.asStateFlow()

  private val _mediaState = MutableStateFlow(MediaState())
  val mediaState: StateFlow<MediaState> = _mediaState.asStateFlow()

  private val _displayState = MutableStateFlow(DisplayState())
  val displayState: StateFlow<DisplayState> = _displayState.asStateFlow()

  private val _batteryState = MutableStateFlow(BatteryState())
  val batteryState: StateFlow<BatteryState> = _batteryState.asStateFlow()

  private val _audioState = MutableStateFlow(AudioState())
  val audioState: StateFlow<AudioState> = _audioState.asStateFlow()

  private val _powerState = MutableStateFlow(PowerState())
  val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

  private val _windowsState = MutableStateFlow(WindowsState())
  val windowsState: StateFlow<WindowsState> = _windowsState.asStateFlow()

  private val _extensionsState = MutableStateFlow(HostExtensionsState())
  val extensionsState: StateFlow<HostExtensionsState> = _extensionsState.asStateFlow()

  private val _extensionVars = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
  val extensionVars: StateFlow<Map<String, Map<String, String>>> = _extensionVars.asStateFlow()

  private val _notificationEvents = MutableSharedFlow<DesktopNotification>(extraBufferCapacity = 32)
  val notificationEvents: SharedFlow<DesktopNotification> = _notificationEvents.asSharedFlow()

  private val ioMutex = Mutex()
  private val connectMutex = Mutex()
  private val socketStateLock = Any()
  @Volatile private var socket: SSLSocket? = null
  @Volatile private var connectingSocket: Socket? = null
  @Volatile private var readerJob: Job? = null
  @Volatile private var lastConnectedAtMs: Long = 0L
  @Volatile private var intentionalDisconnect: Boolean = false
  @Volatile private var networkResetAbort: Boolean = false
  @Volatile private var lastSuppressedError: String? = null

  @Volatile private var pendingPong: CompletableDeferred<Unit>? = null
  @Volatile private var pendingMacro: CompletableDeferred<MacroResult>? = null

  suspend fun connect(
    host: DiscoveredHost,
    suppressUnreachableError: Boolean = false,
  ) = withContext(Dispatchers.IO) {
    connectMutex.withLock {
      connectLocked(host, suppressUnreachableError)
    }
  }

  suspend fun dropStaleConnectionForNetworkChange() = withContext(Dispatchers.IO) {
    val shouldDrop = synchronized(socketStateLock) {
      val current = _state.value
      if (current is ConnectionState.Connected || current is ConnectionState.Connecting) {
        networkResetAbort = true
        true
      } else {
        false
      }
    }
    if (shouldDrop) {
      disconnectInternal(intentional = false, updateStateOnClose = false)
      synchronized(socketStateLock) {
        if (_state.value is ConnectionState.Connected || _state.value is ConnectionState.Connecting) {
          _state.value = ConnectionState.Disconnected
        }
      }
    }
  }

  fun promoteSuppressedError() {
    synchronized(socketStateLock) {
      val err = lastSuppressedError ?: return
      lastSuppressedError = null
      if (_state.value is ConnectionState.Disconnected) {
        _state.value = ConnectionState.Error(err)
      }
    }
  }

  suspend fun handleHostWake(host: DiscoveredHost): Boolean = withContext(Dispatchers.IO) {
    if (host.hostId.isBlank()) {
      Timber.w("Ignoring host wake with blank hostId from %s:%d", host.address, host.tcpPort)
      return@withContext false
    }
    when (val current = _state.value) {
      is ConnectionState.Connecting, is ConnectionState.PendingApproval -> return@withContext false
      is ConnectionState.Connected -> {
        if (current.hostId != host.hostId) return@withContext false
        if (System.currentTimeMillis() - lastConnectedAtMs < WAKE_COOLDOWN_MS) {
          return@withContext false
        }
        if (ping().isSuccess) {
          return@withContext false
        }
      }
      ConnectionState.Disconnected, is ConnectionState.Error -> Unit
    }

    if (!connectMutex.tryLock()) {
      return@withContext false
    }
    try {
      when (val current = _state.value) {
        is ConnectionState.Connecting, is ConnectionState.PendingApproval -> return@withContext false
        is ConnectionState.Connected -> {
          if (current.hostId != host.hostId) return@withContext false
          if (System.currentTimeMillis() - lastConnectedAtMs < WAKE_COOLDOWN_MS) {
            return@withContext false
          }
          if (ping().isSuccess) {
            return@withContext false
          }
        }
        ConnectionState.Disconnected, is ConnectionState.Error -> Unit
      }
      connectLocked(host)
      true
    } finally {
      connectMutex.unlock()
    }
  }

  private fun connectLocked(
    host: DiscoveredHost,
    suppressUnreachableError: Boolean = false,
  ) {
    disconnectInternal(intentional = true, updateStateOnClose = false)
    synchronized(socketStateLock) {
      _lastDisconnectReason.value = null
      intentionalDisconnect = false
      networkResetAbort = false
      lastSuppressedError = null
      _state.value = ConnectionState.Connecting(host)
    }
    Timber.d("Connecting TLS to %s:%d (%s)", host.address, host.tcpPort, host.name)

    try {
      val expectedHostId = host.hostId.trim()
      val tlsSocket = openTlsSocket(host.address, host.tcpPort)
      val abortedAfterOpen = synchronized(socketStateLock) {
        if (intentionalDisconnect || networkResetAbort) {
          _state.value = ConnectionState.Disconnected
          true
        } else {
          socket = tlsSocket
          false
        }
      }
      if (abortedAfterOpen) {
        runCatching { tlsSocket.close() }
        return
      }

      val identity = identityManager.getIdentity()
      val nowSec = System.currentTimeMillis() / 1_000L
      val reqSignPayload = AexDeckProtocol.handshakeRequestSigningPayload(
        deviceId = identity.deviceId,
        deviceName = identity.deviceName,
        publicKeyBase64 = identity.publicKeyBase64,
        timestamp = nowSec,
      )
      val reqSigB64 = Ed25519Crypto.encodeBase64(identityManager.sign(reqSignPayload))

      // 1. Send handshake_req
      val handshakeReq = AexDeckProtocol.buildHandshakeRequest(
        deviceId = identity.deviceId,
        deviceName = identity.deviceName,
        publicKeyBase64 = identity.publicKeyBase64,
        timestamp = nowSec,
        signatureBase64 = reqSigB64,
      )
      FrameCodec.writeFrame(tlsSocket.outputStream, handshakeReq)

      // 2. Read challenge_req
      val chEnv = AexDeckProtocol.decodeEnvelope(
        FrameCodec.readFrame(tlsSocket.inputStream, FrameCodec.PRE_AUTH_MAX_FRAME_BYTES),
      )
      val chDto = AexDeckProtocol.decodePayload<AexDeckProtocol.ChallengeRequestDto>(chEnv.payload)
      if (chEnv.type != AexDeckProtocol.TYPE_CHALLENGE_REQ || chDto == null) {
        val err = chDto?.error?.takeIf { it.isNotBlank() } ?: "Expected challenge_req, got ${chEnv.type}"
        throw IOException(err)
      }
      validateChallengeRequest(chDto)

      // 3. Send challenge_resp
      val challengeRespSig = Ed25519Crypto.encodeBase64(
        identityManager.sign(chDto.challengeHex.toByteArray(Charsets.UTF_8)),
      )
      FrameCodec.writeFrame(tlsSocket.outputStream, AexDeckProtocol.buildChallengeResponse(challengeRespSig))

      // 4. Read handshake_resp (may be pending_approval followed by approved/rejected/error)
      val firstResp = readAndVerifyHandshakeResponse(
        socket = tlsSocket,
        challengeHex = chDto.challengeHex,
        challengeTs = chDto.timestamp,
        challengeHostSig = chDto.hostSignature,
        expectedHostId = expectedHostId,
      )

      when (firstResp.status) {
        AexDeckProtocol.STATUS_APPROVED -> {
          completeAuthenticatedSession(tlsSocket, host, firstResp)
        }
        AexDeckProtocol.STATUS_PENDING_APPROVAL -> {
          Timber.i("Pairing pending approval on host %s", firstResp.hostId.take(10))
          val publishedPending = synchronized(socketStateLock) {
            if (intentionalDisconnect || networkResetAbort || socket !== tlsSocket || tlsSocket.isClosed) {
              false
            } else {
              _state.value = ConnectionState.PendingApproval(host, firstResp.hostId)
              true
            }
          }
          if (!publishedPending) {
            throw IOException("Connection aborted before pending approval")
          }
          tlsSocket.soTimeout = PENDING_APPROVAL_TIMEOUT_MS
          val finalResp = readAndVerifyHandshakeResponse(
            socket = tlsSocket,
            challengeHex = chDto.challengeHex,
            challengeTs = chDto.timestamp,
            challengeHostSig = chDto.hostSignature,
            expectedHostId = expectedHostId.ifBlank { firstResp.hostId },
          )
          if (finalResp.status != AexDeckProtocol.STATUS_APPROVED) {
            throw IOException(finalResp.error.ifBlank { "Pairing ${finalResp.status}" })
          }
          completeAuthenticatedSession(tlsSocket, host, finalResp)
        }
        else -> throw IOException(firstResp.error.ifBlank { "Handshake ${firstResp.status}" })
      }
    } catch (e: Exception) {
      val wasIntentional = intentionalDisconnect
      val wasNetworkReset = networkResetAbort
      Timber.w(e, "TLS connect ended (intentional=%s, networkReset=%s)", wasIntentional, wasNetworkReset)
      disconnectInternal(intentional = wasIntentional, updateStateOnClose = false)
      synchronized(socketStateLock) {
        _state.value = when {
          wasIntentional || wasNetworkReset -> {
            lastSuppressedError = null
            ConnectionState.Disconnected
          }
          suppressUnreachableError && isReachabilityError(e) -> {
            lastSuppressedError = formatConnectError(e)
            ConnectionState.Disconnected
          }
          else -> {
            lastSuppressedError = null
            ConnectionState.Error(formatConnectError(e))
          }
        }
      }
    }
  }

  internal fun isReachabilityError(error: Throwable): Boolean {
    if (error is ConnectException ||
      error is NoRouteToHostException ||
      error is SocketTimeoutException ||
      error is UnknownHostException
    ) {
      return true
    }
    val msg = error.message.orEmpty()
    return msg.contains("ENETUNREACH", ignoreCase = true) ||
      msg.contains("EHOSTUNREACH", ignoreCase = true) ||
      msg.contains("ECONNREFUSED", ignoreCase = true) ||
      msg.contains("ECONNRESET", ignoreCase = true) ||
      msg.contains("timed out", ignoreCase = true) ||
      msg.contains("unreachable", ignoreCase = true)
  }

  internal fun formatConnectError(error: Throwable): String {
    val raw = error.message.orEmpty()
    return when {
      error is NoRouteToHostException ||
        raw.contains("ENETUNREACH", ignoreCase = true) ||
        raw.contains("EHOSTUNREACH", ignoreCase = true) ->
        "Can't reach Ubuntu host on this Wi-Fi. Make sure both devices are on the same network and port 8443/18443 is open."
      error is ConnectException ||
        raw.contains("ECONNREFUSED", ignoreCase = true) ->
        "Ubuntu host refused the connection. Make sure AEXDeck is running (and check Dev vs Prod mode)."
      error is SocketTimeoutException ||
        raw.contains("timed out", ignoreCase = true) ->
        "Connection timed out. Check that AEXDeck is running and not blocked by firewall (UFW)."
      raw.isNotBlank() -> raw
      else -> "Connection failed"
    }
  }

  private fun completeAuthenticatedSession(
    tlsSocket: SSLSocket,
    host: DiscoveredHost,
    resp: VerifiedHandshakeResponse,
  ) {
    identityManager.pinHostPublicKey(resp.hostId, resp.hostPublicKey)
    tlsSocket.soTimeout = 0
    tlsSocket.keepAlive = true
    val published = synchronized(socketStateLock) {
      if (intentionalDisconnect || networkResetAbort || socket !== tlsSocket || tlsSocket.isClosed) {
        false
      } else {
        lastConnectedAtMs = System.currentTimeMillis()
        _volumeState.value = VolumeState()
        _mediaState.value = MediaState()
        _displayState.value = DisplayState()
        _batteryState.value = BatteryState()
        _audioState.value = AudioState()
        _powerState.value = PowerState()
        _windowsState.value = WindowsState()
        _extensionsState.value = HostExtensionsState()
        _extensionVars.value = emptyMap()
        _state.value = ConnectionState.Connected(
          host = host,
          hostId = resp.hostId,
          hostVersion = resp.hostVersion,
        )
        true
      }
    }
    if (!published) {
      runCatching { tlsSocket.close() }
      synchronized(socketStateLock) {
        if (_state.value !is ConnectionState.Connected) {
          _state.value = ConnectionState.Disconnected
        }
      }
      return
    }
    Timber.i("Authenticated session established with %s (%s)", host.name, resp.hostId.take(10))
    startReaderLoop(tlsSocket)
  }

  internal fun setActiveSocketForTest(tlsSocket: SSLSocket?) {
    synchronized(socketStateLock) {
      socket = tlsSocket
    }
  }

  private fun startReaderLoop(tlsSocket: SSLSocket) {
    val job = clientScope.launch {
      var loopError: Throwable? = null
      try {
        while (socket === tlsSocket && !tlsSocket.isClosed) {
          val frame = FrameCodec.readFrame(tlsSocket.inputStream)
          val env = AexDeckProtocol.decodeEnvelope(frame)
          if (handleReaderEnvelope(tlsSocket, env)) {
            break
          }
        }
      } catch (e: Exception) {
        loopError = e
      } finally {
        var pongToFail: CompletableDeferred<Unit>? = null
        var macroToFail: CompletableDeferred<MacroResult>? = null
        val wasActive = synchronized(socketStateLock) {
          if (socket === tlsSocket) {
            socket = null
            pongToFail = pendingPong
            pendingPong = null
            macroToFail = pendingMacro
            pendingMacro = null
            _extensionsState.value = HostExtensionsState()
            _extensionVars.value = emptyMap()
            if (_state.value is ConnectionState.Connected) {
              _state.value = ConnectionState.Disconnected
            }
            true
          } else {
            false
          }
        }
        if (loopError != null) {
          Timber.d(loopError, "Session reader loop exited (active=%s)", wasActive)
        }
        if (wasActive) {
          val cause = loopError ?: IOException("Connection closed")
          pongToFail?.completeExceptionally(cause)
          macroToFail?.completeExceptionally(cause)
          runCatching { tlsSocket.close() }
        }
      }
    }
    val previousJob = synchronized(socketStateLock) {
      val prev = readerJob
      if (socket === tlsSocket) {
        readerJob = job
      } else {
        job.cancel()
      }
      prev
    }
    previousJob?.cancel()
  }

  internal fun handleReaderEnvelope(
    tlsSocket: SSLSocket,
    env: AexDeckProtocol.EnvelopeDto,
  ): Boolean {
    when (env.type) {
      AexDeckProtocol.TYPE_PONG -> {
        val pong = synchronized(socketStateLock) {
          if (socket === tlsSocket) pendingPong else null
        }
        pong?.complete(Unit)
      }
      AexDeckProtocol.TYPE_MACRO_RESP -> {
        val dto = AexDeckProtocol.decodePayload<AexDeckProtocol.MacroCommandResponseDto>(env.payload)
        val result = MacroResult(
          success = dto?.success ?: false,
          output = dto?.output.orEmpty(),
          error = dto?.error.orEmpty(),
        )
        if (result.success && result.output.isNotBlank()) {
          publishMacroOutputState(result.output, expectedSocket = tlsSocket)
        }
        val macro = synchronized(socketStateLock) {
          if (socket === tlsSocket) pendingMacro else null
        }
        macro?.complete(result)
      }
      AexDeckProtocol.TYPE_VOLUME_STATE -> {
        AexDeckProtocol.parseVolumeState(env.payload)?.let { publishVolumeDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_MEDIA_STATE -> {
        AexDeckProtocol.parseMediaState(env.payload)?.let { publishMediaDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_DISPLAY_STATE -> {
        AexDeckProtocol.parseDisplayState(env.payload)?.let { publishDisplayDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_BATTERY_STATE -> {
        AexDeckProtocol.parseBatteryState(env.payload)?.let { publishBatteryDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_AUDIO_STATE -> {
        AexDeckProtocol.parseAudioState(env.payload)?.let { publishAudioDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_POWER_STATE -> {
        AexDeckProtocol.parsePowerState(env.payload)?.let { publishPowerDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_WINDOWS_STATE -> {
        AexDeckProtocol.parseWindowsState(env.payload)?.let { publishWindowsDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_EXTENSIONS_STATE -> {
        val payload = env.payload
        if (payload == null || payload is JsonNull || payload is JsonObject) {
          val parsed = AexDeckProtocol.parseExtensionsState(payload)
          synchronized(socketStateLock) {
            if (socket === tlsSocket) {
              _extensionsState.value = parsed
              if (parsed.synced) {
                if (!parsed.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
                  _displayState.value = DisplayState()
                }
                if (!parsed.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
                  _batteryState.value = BatteryState()
                }
                if (!parsed.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) {
                  _powerState.value = PowerState()
                }
                if (!parsed.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
                  _windowsState.value = WindowsState()
                }
                val prunedVars = _extensionVars.value.filterKeys { extId ->
                  parsed.isExtensionEnabled(extId)
                }
                if (prunedVars.size != _extensionVars.value.size) {
                  _extensionVars.value = prunedVars
                }
              }
            }
          }
        }
      }
      AexDeckProtocol.TYPE_EXTENSION_VARS_STATE -> {
        AexDeckProtocol.parseExtensionVarsState(env.payload)?.let { dto ->
          synchronized(socketStateLock) {
            if (socket === tlsSocket && _extensionsState.value.isExtensionEnabled(dto.extensionId)) {
              val current = _extensionVars.value
              _extensionVars.value = when {
                dto.variables.isEmpty() -> current - dto.extensionId
                current.containsKey(dto.extensionId) || current.size < AexDeckProtocol.MAX_EXTENSIONS_COUNT ->
                  current + (dto.extensionId to dto.variables)
                else -> current
              }
            }
          }
        }
      }
      AexDeckProtocol.TYPE_NOTIFICATION_EVENT -> {
        AexDeckProtocol.parseNotificationEvent(env.payload)?.let { publishNotificationDto(tlsSocket, it) }
      }
      AexDeckProtocol.TYPE_DISCONNECT -> {
        val reason = AexDeckProtocol.parseDisconnectPayload(env.payload)?.reason.orEmpty()
        val isActiveSocket = synchronized(socketStateLock) {
          if (socket === tlsSocket) {
            _lastDisconnectReason.value = reason
            true
          } else {
            false
          }
        }
        if (isActiveSocket) {
          Timber.i("Host sent disconnect notice (reason=%s)", reason)
        }
        return true
      }
    }
    return false
  }

  private fun publishMacroOutputState(output: String, expectedSocket: SSLSocket) {
    if (output.length > MAX_STATE_PAYLOAD_CHARS) return
    val trimmed = output.trimStart()
    if (!trimmed.startsWith('{')) return
    val element = runCatching { AexDeckProtocol.json.parseToJsonElement(trimmed) }.getOrNull() ?: return
    when {
      AexDeckProtocol.parseVolumeState(element)?.let { publishVolumeDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parseMediaState(element)?.let { publishMediaDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parseDisplayState(element)?.let { publishDisplayDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parseBatteryState(element)?.let { publishBatteryDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parseAudioState(element)?.let { publishAudioDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parsePowerState(element)?.let { publishPowerDto(expectedSocket, it); true } == true -> return
      AexDeckProtocol.parseWindowsState(element)?.let { publishWindowsDto(expectedSocket, it); true } == true -> return
    }
  }

  private fun publishVolumeDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.VolumeStateDto) {
    val state = VolumeState(
      volume = dto.volume,
      muted = dto.muted,
      available = dto.available,
      sinkName = dto.sinkName,
      lastNonZeroVolume = dto.lastNonZeroVolume,
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket) {
        _volumeState.value = state
      }
    }
  }

  private fun publishMediaDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.MediaStateDto) {
    val state = MediaState(
      available = dto.available,
      hasActivePlayer = dto.hasActivePlayer,
      playerId = dto.playerId,
      playerName = dto.playerName,
      desktopEntry = dto.desktopEntry,
      title = dto.title,
      artist = dto.artist,
      album = dto.album,
      playbackStatus = MediaPlaybackStatus.fromWire(dto.playbackStatus),
      canPlay = dto.canPlay,
      canPause = dto.canPause,
      canGoNext = dto.canGoNext,
      canGoPrevious = dto.canGoPrevious,
      canSeek = dto.canSeek,
      artworkId = dto.artworkId,
      artworkUrl = AexDeckProtocol.sanitizeArtworkUrl(dto.artworkUrl),
      artworkInline = dto.artworkInline,
      players = dto.players.map { p ->
        MediaPlayerSummary(
          playerId = p.playerId,
          playerName = p.playerName,
          playbackStatus = MediaPlaybackStatus.fromWire(p.playbackStatus),
        )
      },
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket) {
        _mediaState.value = state
      }
    }
  }

  private fun publishDisplayDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.DisplayStateDto) {
    val state = DisplayState(
      available = dto.available,
      displays = dto.displays.map { d ->
        DisplayInfo(
          id = d.id,
          name = d.name,
          connector = d.connector,
          isBuiltin = d.isBuiltin,
          brightness = d.brightness.coerceIn(0, 100),
          available = d.available,
          backend = d.backend,
          unavailableReason = d.unavailableReason,
        )
      },
      nightLight = NightLightState(
        supported = dto.nightLight.supported,
        enabled = dto.nightLight.enabled,
        active = dto.nightLight.active,
        temperature = dto.nightLight.temperature,
        minTemperature = dto.nightLight.minTemperature,
        maxTemperature = dto.nightLight.maxTemperature,
      ),
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket && _extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
        _displayState.value = state
      }
    }
  }

  private fun publishBatteryDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.BatteryStateDto) {
    val state = BatteryState(
      available = dto.available,
      devices = dto.devices.map { d ->
        BatteryDevice(
          id = d.id,
          name = d.name,
          category = d.category,
          connectionType = d.connectionType,
          isHostBattery = d.isHostBattery,
          percentage = d.percentage.coerceIn(0, 100),
          isCoarse = d.isCoarse,
          coarseLevel = d.coarseLevel,
          powerState = BatteryPowerState.fromWire(d.state),
          warningLevel = BatteryWarningLevel.fromWire(d.warningLevel),
          timeToEmptySec = d.timeToEmptySec.coerceAtLeast(0L),
          timeToFullSec = d.timeToFullSec.coerceAtLeast(0L),
          capacityPercent = d.capacityPercent.coerceIn(0, 100),
          updatedAtSec = d.updatedAt.coerceAtLeast(0L),
          source = d.source,
          components = d.components.map { c ->
            com.aexdeck.client.domain.model.BatteryComponent(
              id = c.id,
              label = c.label,
              percentage = c.percentage.coerceIn(0, 100),
              available = c.available,
              charging = c.charging,
              stale = c.stale,
              placement = c.placement,
              updatedAtSec = c.updatedAt.coerceAtLeast(0L),
            )
          },
        )
      },
      bluezHint = BlueZBatteryHint(
        show = dto.bluezHint.show,
        experimentalEnabled = dto.bluezHint.experimentalEnabled,
        missingDevices = dto.bluezHint.missingDevices,
      ),
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket && _extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
        _batteryState.value = state
      }
    }
  }

  private fun publishAudioDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.AudioStateDto) {
    val state = AudioState(
      available = dto.available,
      defaultSinkName = dto.defaultSinkName,
      defaultSourceName = dto.defaultSourceName,
      micVolume = dto.micVolume.coerceIn(0, 100),
      micMuted = dto.micMuted,
      micAvailable = dto.micAvailable,
      micInUse = dto.micInUse,
      micActiveApps = dto.micActiveApps,
      sinks = dto.sinks.map { s ->
        AudioSink(
          index = s.index,
          name = s.name,
          description = s.description,
          deviceType = s.deviceType,
          volume = s.volume.coerceIn(0, 100),
          muted = s.muted,
          isDefault = s.isDefault,
          state = s.state,
        )
      },
      sources = dto.sources.map { s ->
        AudioSource(
          index = s.index,
          name = s.name,
          description = s.description,
          deviceType = s.deviceType,
          volume = s.volume.coerceIn(0, 100),
          muted = s.muted,
          isDefault = s.isDefault,
        )
      },
      appStreams = dto.appStreams.map { a ->
        AudioAppStream(
          id = a.id,
          appName = a.appName,
          streamName = a.streamName,
          binary = a.binary,
          sinkIndex = a.sinkIndex,
          sinkName = a.sinkName,
          volume = a.volume.coerceIn(0, 100),
          muted = a.muted,
        )
      },
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket) {
        _audioState.value = state
      }
    }
  }

  private fun publishPowerDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.PowerStateDto) {
    val state = PowerState(
      available = dto.available,
      profileAvailable = dto.profileAvailable,
      activeProfile = PowerProfile.fromWire(dto.activeProfile),
      availableProfiles = dto.availableProfiles.mapNotNull { PowerProfile.fromWire(it) },
      performanceDegraded = dto.performanceDegraded,
      actions = PowerActionsCapabilities(
        canSuspend = dto.actions.canSuspend,
        canRestart = dto.actions.canRestart,
        canShutdown = dto.actions.canShutdown,
      ),
      fan = FanState(
        supported = dto.fan.supported,
        controllable = dto.fan.controllable,
        setupRequired = dto.fan.setupRequired,
        mode = FanMode.fromWire(dto.fan.mode),
        driver = dto.fan.driver,
        fans = dto.fan.fans.map { f ->
          FanReading(
            id = f.id,
            label = f.label,
            rpm = f.rpm.coerceAtLeast(0),
          )
        },
      ),
      thermal = ThermalState(
        available = dto.thermal.available,
        sensors = dto.thermal.sensors.map { s ->
          ThermalSensor(
            id = s.id,
            label = s.label,
            tempC = s.tempC,
            source = s.source,
          )
        },
      ),
      resources = dto.resources?.let { r ->
        SystemResourcesState(
          available = r.available,
          cpuPercent = r.cpuPercent,
          memoryUsedBytes = r.memoryUsedBytes,
          memoryTotalBytes = r.memoryTotalBytes,
          memoryPercent = r.memoryPercent,
          swapUsedBytes = r.swapUsedBytes,
          swapTotalBytes = r.swapTotalBytes,
          diskUsedBytes = r.diskUsedBytes,
          diskTotalBytes = r.diskTotalBytes,
          diskPercent = r.diskPercent,
          disks = r.disks.map { d ->
            DiskMountUsage(
              mount = d.mount,
              usedBytes = d.usedBytes,
              totalBytes = d.totalBytes,
              percent = d.percent,
            )
          },
          netRxBytesPerSec = r.netRxBytesPerSec,
          netTxBytesPerSec = r.netTxBytesPerSec,
          uptimeSec = r.uptimeSec,
        )
      },
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket && _extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) {
        _powerState.value = state
      }
    }
  }

  private fun publishNotificationDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.NotificationEventDto) {
    val notification = DesktopNotification(
      id = dto.id,
      appName = dto.appName,
      summary = dto.summary,
      body = dto.body,
      replacesId = dto.replacesId,
      urgency = dto.urgency,
      timestampSec = dto.timestamp,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket && _extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)) {
        _notificationEvents.tryEmit(notification)
      }
    }
  }

  private fun publishWindowsDto(expectedSocket: SSLSocket, dto: AexDeckProtocol.WindowsStateDto) {
    val state = WindowsState(
      available = dto.available,
      setupRequired = dto.setupRequired,
      setupHint = dto.setupHint,
      bridgeVersion = dto.bridgeVersion,
      activeWorkspace = dto.activeWorkspace,
      workspaceCount = dto.workspaceCount,
      focusedWindowId = dto.focusedWindowId,
      windows = dto.windows.map { w ->
        DesktopWindow(
          id = w.id,
          title = w.title,
          appName = w.appName,
          desktopId = w.desktopId,
          iconId = w.iconId,
          workspaceIndex = w.workspaceIndex,
          monitorIndex = w.monitorIndex,
          monitorName = w.monitorName,
          focused = w.focused,
          minimized = w.minimized,
          demandsAttention = w.demandsAttention,
        )
      },
      synced = true,
    )
    synchronized(socketStateLock) {
      if (socket === expectedSocket && _extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
        _windowsState.value = state
      }
    }
  }

  suspend fun disconnect() = withContext(Dispatchers.IO) {
    disconnectInternal(intentional = true)
  }

  suspend fun ping(): Result<Long> = withContext(Dispatchers.IO) {
    ioMutex.withLock {
      val deferred = CompletableDeferred<Unit>()
      val s = synchronized(socketStateLock) {
        val current = socket ?: return@synchronized null
        if (current.isClosed) return@synchronized null
        pendingPong = deferred
        current
      } ?: return@withLock Result.failure(IOException("Not connected"))

      try {
        val startMs = System.currentTimeMillis()
        FrameCodec.writeFrame(s.outputStream, AexDeckProtocol.encodeEnvelope(AexDeckProtocol.TYPE_PING))
        withContext(NonCancellable) {
          withTimeout(COMMAND_TIMEOUT_MS) {
            deferred.await()
          }
        }
        Result.success(System.currentTimeMillis() - startMs)
      } catch (e: TimeoutCancellationException) {
        disconnectInternal(intentional = false, expectedSocket = s)
        Result.failure(e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        disconnectInternal(intentional = false, expectedSocket = s)
        Result.failure(e)
      } catch (e: Exception) {
        Result.failure(e)
      } finally {
        synchronized(socketStateLock) {
          if (pendingPong === deferred) {
            pendingPong = null
          }
        }
      }
    }
  }

  suspend fun sendMacro(
    macroId: String,
    action: String,
    params: JsonElement? = null,
  ): MacroResult = withContext(Dispatchers.IO) {
    ioMutex.withLock {
      val deferred = CompletableDeferred<MacroResult>()
      val s = synchronized(socketStateLock) {
        val current = socket ?: return@synchronized null
        if (current.isClosed) return@synchronized null
        pendingMacro = deferred
        current
      } ?: return@withLock MacroResult(success = false, error = "Not connected")

      try {
        val req = AexDeckProtocol.buildMacroCommand(
          macroId = macroId,
          action = action,
          params = params,
        )
        FrameCodec.writeFrame(s.outputStream, req)
        // Once written to the TCP stream, always drain the matching response (or disconnect/timeout)
        // before releasing ioMutex so request/response framing never desynchronizes.
        withContext(NonCancellable) {
          withTimeout(COMMAND_TIMEOUT_MS) {
            deferred.await()
          }
        }
      } catch (e: TimeoutCancellationException) {
        disconnectInternal(intentional = false, expectedSocket = s)
        MacroResult(success = false, error = e.message ?: "Macro dispatch timed out")
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        disconnectInternal(intentional = false, expectedSocket = s)
        MacroResult(success = false, error = e.message ?: "Macro dispatch failed")
      } catch (e: Exception) {
        MacroResult(success = false, error = e.message ?: "Macro dispatch failed")
      } finally {
        synchronized(socketStateLock) {
          if (pendingMacro === deferred) {
            pendingMacro = null
          }
        }
      }
    }
  }

  internal fun validateChallengeRequest(chDto: AexDeckProtocol.ChallengeRequestDto) {
    if (chDto.protocolVersion != AexDeckProtocol.VERSION) {
      throw IOException("Unsupported challenge protocol version")
    }
    if (!AexDeckProtocol.isValidChallengeHex(chDto.challengeHex)) {
      throw IOException("Invalid challenge nonce format")
    }
    if (chDto.hostSignature.isBlank()) {
      throw IOException("Missing challenge host signature")
    }
    validateTimestamp(chDto.timestamp, "challenge")
  }

  private fun readAndVerifyHandshakeResponse(
    socket: SSLSocket,
    challengeHex: String,
    challengeTs: Long,
    challengeHostSig: String,
    expectedHostId: String = "",
  ): VerifiedHandshakeResponse {
    val env = AexDeckProtocol.decodeEnvelope(
      FrameCodec.readFrame(socket.inputStream, FrameCodec.PRE_AUTH_MAX_FRAME_BYTES),
    )
    val dto = AexDeckProtocol.decodePayload<AexDeckProtocol.HandshakeResponseDto>(env.payload)
    if (env.type != AexDeckProtocol.TYPE_HANDSHAKE_RESP || dto == null) {
      throw IOException("Expected handshake_resp, got ${env.type}")
    }
    return verifyHandshakeResponse(
      dto = dto,
      challengeHex = challengeHex,
      challengeTs = challengeTs,
      challengeHostSig = challengeHostSig,
      expectedHostId = expectedHostId,
    )
  }

  internal fun verifyHandshakeResponse(
    dto: AexDeckProtocol.HandshakeResponseDto,
    challengeHex: String,
    challengeTs: Long,
    challengeHostSig: String,
    expectedHostId: String = "",
  ): VerifiedHandshakeResponse {
    if (dto.protocolVersion != AexDeckProtocol.VERSION) {
      throw IOException("Unsupported handshake response protocol version")
    }

    validateTimestamp(dto.timestamp, "handshake_resp")

    val hostPubKey = Ed25519Crypto.decodeBase64(dto.hostPublicKey)
    if (Ed25519Crypto.deviceId(hostPubKey) != dto.hostId) {
      throw IOException("Host ID does not match host public key")
    }

    val normalizedExpectedHostId = expectedHostId.trim()
    if (normalizedExpectedHostId.isNotBlank()) {
      if (dto.hostId != normalizedExpectedHostId) {
        throw IOException("Host ID mismatch: expected $normalizedExpectedHostId, got ${dto.hostId}")
      }
      val expectedPinnedPubKey = identityManager.getPinnedHostPublicKey(normalizedExpectedHostId)
      if (expectedPinnedPubKey != null && expectedPinnedPubKey != dto.hostPublicKey) {
        throw IOException("Host public key changed from pinned identity")
      }
    }

    val pinnedPubKey = identityManager.getPinnedHostPublicKey(dto.hostId)
    if (pinnedPubKey != null && pinnedPubKey != dto.hostPublicKey) {
      throw IOException("Host public key changed from pinned identity")
    }

    val respPayloadBytes = AexDeckProtocol.handshakeResponseSigningPayload(
      status = dto.status,
      hostId = dto.hostId,
      hostPublicKeyBase64 = dto.hostPublicKey,
      timestamp = dto.timestamp,
    )
    val respSigBytes = Ed25519Crypto.decodeBase64(dto.signature)
    if (!Ed25519Crypto.verify(hostPubKey, respPayloadBytes, respSigBytes)) {
      throw IOException("Invalid host handshake signature")
    }

    val challengePayloadBytes = AexDeckProtocol.challengeSigningPayload(challengeHex, challengeTs)
    val challengeSigBytes = Ed25519Crypto.decodeBase64(challengeHostSig)
    if (!Ed25519Crypto.verify(hostPubKey, challengePayloadBytes, challengeSigBytes)) {
      throw IOException("Invalid host challenge signature")
    }

    return VerifiedHandshakeResponse(
      status = dto.status,
      hostId = dto.hostId,
      hostPublicKey = dto.hostPublicKey,
      hostVersion = dto.hostVersion,
      error = dto.error,
    )
  }

  private fun validateTimestamp(timestamp: Long, label: String) {
    val nowSec = System.currentTimeMillis() / 1_000L
    if (abs(nowSec - timestamp) > AexDeckProtocol.TIMESTAMP_WINDOW_SECONDS) {
      throw IOException("$label timestamp outside ±5m window")
    }
  }

  @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
  private fun openTlsSocket(address: String, port: Int): SSLSocket {
    val trustManagers = arrayOf<TrustManager>(
      object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
      },
    )
    val sslContext = SSLContext.getInstance("TLS")
    sslContext.init(null, trustManagers, SecureRandom())

    val localNetwork = networkMonitor?.getActiveLocalNetwork()
    var rawSocket: Socket? = null
    var tlsSocket: SSLSocket? = null

    try {
      if (localNetwork != null) {
        val boundSocket = runCatching { localNetwork.socketFactory.createSocket() }.getOrNull()
        if (boundSocket != null) {
          rawSocket = boundSocket
          synchronized(socketStateLock) {
            if (intentionalDisconnect || networkResetAbort) {
              runCatching { boundSocket.close() }
              throw IOException("Disconnected")
            }
            connectingSocket = boundSocket
          }
          boundSocket.keepAlive = true
          boundSocket.tcpNoDelay = true
          boundSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
          boundSocket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
          tlsSocket = sslContext.socketFactory.createSocket(boundSocket, address, port, true) as SSLSocket
          synchronized(socketStateLock) {
            if (intentionalDisconnect || networkResetAbort) {
              runCatching { tlsSocket.close() }
              throw IOException("Disconnected")
            }
            connectingSocket = tlsSocket
          }
        }
      }

      if (tlsSocket == null) {
        val created = sslContext.socketFactory.createSocket() as SSLSocket
        tlsSocket = created
        synchronized(socketStateLock) {
          if (intentionalDisconnect || networkResetAbort) {
            runCatching { created.close() }
            throw IOException("Disconnected")
          }
          connectingSocket = created
        }
        created.keepAlive = true
        created.tcpNoDelay = true
        created.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
        created.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
      }

      tlsSocket.enabledProtocols = tlsSocket.supportedProtocols
        .filter { it == "TLSv1.2" || it == "TLSv1.3" }
        .toTypedArray()
      tlsSocket.startHandshake()
      return tlsSocket
    } catch (e: Exception) {
      runCatching { tlsSocket?.close() }
      runCatching { rawSocket?.close() }
      throw e
    } finally {
      synchronized(socketStateLock) {
        if (connectingSocket === tlsSocket || connectingSocket === rawSocket) {
          connectingSocket = null
        }
      }
    }
  }

  private fun disconnectInternal(
    intentional: Boolean,
    expectedSocket: SSLSocket? = null,
    updateStateOnClose: Boolean = true,
  ) {
    var active: SSLSocket? = null
    var connecting: Socket? = null
    var pongToFail: CompletableDeferred<Unit>? = null
    var macroToFail: CompletableDeferred<MacroResult>? = null
    var jobToCancel: Job? = null

    synchronized(socketStateLock) {
      if (expectedSocket != null) {
        if (socket !== expectedSocket) {
          return
        }
        active = socket
        socket = null
        pongToFail = pendingPong
        pendingPong = null
        macroToFail = pendingMacro
        pendingMacro = null
        jobToCancel = readerJob
        readerJob = null
        _extensionsState.value = HostExtensionsState()
        _extensionVars.value = emptyMap()
        if (updateStateOnClose && _state.value is ConnectionState.Connected) {
          _state.value = ConnectionState.Disconnected
        }
      } else {
        if (intentional) {
          intentionalDisconnect = true
        }
        active = socket
        socket = null
        connecting = connectingSocket
        connectingSocket = null
        pongToFail = pendingPong
        pendingPong = null
        macroToFail = pendingMacro
        pendingMacro = null
        jobToCancel = readerJob
        readerJob = null
        _extensionsState.value = HostExtensionsState()
        _extensionVars.value = emptyMap()
        if (updateStateOnClose) {
          _state.value = ConnectionState.Disconnected
        }
      }
    }

    jobToCancel?.cancel()
    val cause = IOException("Disconnected")
    pongToFail?.completeExceptionally(cause)
    macroToFail?.completeExceptionally(cause)
    runCatching { connecting?.close() }
    val socketToNotify = active
    if (intentional && updateStateOnClose && socketToNotify != null && !socketToNotify.isClosed) {
      runCatching {
        FrameCodec.writeFrame(
          socketToNotify.outputStream,
          AexDeckProtocol.encodeDisconnect(AexDeckProtocol.DISCONNECT_REASON_MANUAL),
        )
      }
    }
    runCatching { active?.close() }
  }

  internal data class VerifiedHandshakeResponse(
    val status: String,
    val hostId: String,
    val hostPublicKey: String,
    val hostVersion: String = "",
    val error: String,
  )

  internal companion object {
    const val CONNECT_TIMEOUT_MS = 5_000
    const val HANDSHAKE_READ_TIMEOUT_MS = 15_000
    const val PENDING_APPROVAL_TIMEOUT_MS = 130_000
    const val COMMAND_TIMEOUT_MS = 20_000L
    const val WAKE_COOLDOWN_MS = 3_000L
    const val MAX_STATE_PAYLOAD_CHARS = 256 * 1024
  }
}
