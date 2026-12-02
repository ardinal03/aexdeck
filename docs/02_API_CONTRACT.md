# Spesifikasi Kontrak API (API_CONTRACT.md)

# Ubuntu Control Panel — API & SSE Contract Specification

Dokumen ini menentukan spesifikasi lengkap REST API, stream real-time Server-Sent Events (SSE), kode error standar, dan pemetaan Data Transfer Object (DTO) antara **Android Client (Kotlin)** dan **Ubuntu Agent (Go)**.

---

## 1. Prinsip Umum Komunikasi API

### Prototipe Protokol & Port
- **Protokol:** HTTPS (HTTP/1.1 over TLS 1.2+) dengan sertifikat identity LAN persisten. TLS minimum 1.2.
- **Default Port Agent:** `8080`.
- **Base Path:** `/api/v1`.
- **Content-Type Request/Response:** `application/json; charset=utf-8`.
- **Stream Content-Type:** `text/event-stream; charset=utf-8`.

### Autentikasi Header
Setiap request HTTP REST (kecuali `/health` dan `/pair`) wajib menyertakan header Authorization:
```http
Authorization: Bearer <auth_token>
```

---

## 2. Format Respons Standar & Kode Error

### A. Struktur JSON Respons Standar

#### Respons Sukses (`HTTP 200 OK` / `HTTP 201 Created`)
```json
{
  "success": true,
  "data": { ... },
  "error": null
}
```

#### Respons Gagal (`HTTP 400` / `401` / `403` / `404` / `500` / `503`)
```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "INVALID_PIN",
    "message": "PIN pairing yang dimasukkan tidak valid."
  }
}
```

### B. Daftar Kode Error Standar (`error.code`)

| Kode Error | HTTP Status | Keterangan / Penyebab |
| :--- | :--- | :--- |
| `INVALID_PIN` | `401 Unauthorized` | PIN pairing 6-digit salah atau kedaluwarsa. |
| `UNAUTHORIZED` | `401 Unauthorized` | Token Bearer tidak ada, tidak valid, atau telah dicabut. |
| `INVALID_PARAMETER` | `400 Bad Request` | Parameter request (misal persentase volume) di luar batasan valid. |
| `APP_NOT_ALLOWED` | `403 Forbidden` | Mencoba meluncurkan aplikasi yang tidak ada di allowlist. |
| `APP_LAUNCH_FAILED` | `500 Internal Error` | Gagal mengeksekusi aplikasi terdaftar di OS Ubuntu. |
| `CHROME_CDP_UNAVAILABLE` | `503 Service Unavailable` | Chrome DevTools Protocol (port 9222) tidak merespons. |
| `TAB_NOT_FOUND` | `404 Not Found` | ID atau indeks tab Chrome tidak ditemukan. |
| `AUDIO_SERVICE_ERROR` | `500 Internal Error` | Perintah `pactl` gagal dieksekusi. |
| `MEDIA_SERVICE_ERROR` | `500 Internal Error` | D-Bus MPRIS player tidak ditemukan atau gagal merespons. |
| `COMMAND_FAILED` | `500 Internal Error` | Kegagalan umum saat mengeksekusi perintah internal. |

---

## 3. Modul Core & Pairing Endpoints

### A. Health Check
Memeriksa status keaktifan agent tanpa perlu autentikasi.

- **Method / Path:** `GET /api/v1/health`
- **Auth Required:** No
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "status": "online",
    "version": "1.0.0",
    "uptime_seconds": 3600
  },
  "error": null
}
```

---

### B. Pairing Client
Melakukan handshake pairing menggunakan PIN 6-digit yang ditampilkan oleh agent. PIN dibuat secara acak pada startup, berlaku selama **24 jam**, dan hanya dapat digunakan sekali.

Setelah berhasil atau kedaluwarsa, PIN dibersihkan dari konfigurasi. Sebuah PIN yang sudah dipakai atau kedaluwarsa mengembalikan `INVALID_PIN` dengan HTTP `401 Unauthorized`.


- **Method / Path:** `POST /api/v1/pair`
- **Auth Required:** No
- **Request Body:**
```json
{
  "pin": "482910",
  "client_name": "Huawei MatePad 11.5"
}
```
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "auth_token": "ucp_tok_a8f9b2c3d4e5f67890123456789abcdef",
    "client_id": "matepad-115-01",
    "paired_at": 1710000000
  },
  "error": null
}
```
- **Response Error `401 Unauthorized`:**
```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "INVALID_PIN",
    "message": "PIN pairing yang dimasukkan tidak valid."
  }
}
```

---

### C. Unpair Client
Mencabut token pairing dari client.

- **Method / Path:** `POST /api/v1/unpair`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "message": "Client successfully unpaired"
  },
  "error": null
}
```

---

### D. Device Management

Seluruh endpoint ini memerlukan Bearer token dan mengembalikan data perangkat tanpa `auth_token_hash`.

- `GET /api/v1/devices`: daftar perangkat paired.
- `PATCH /api/v1/devices/{id}`: ubah nama perangkat.

```json
{"client_name":"Tablet Ruang Tamu"}
```

- `DELETE /api/v1/devices/{id}`: revoke satu perangkat secara atomik.

Response daftar:

```json
{
  "success": true,
  "data": [
    {
      "client_id": "matepad-115-01",
      "client_name": "Huawei MatePad 11.5",
      "paired_at": 1710000000,
      "last_seen_at": 1710000100,
      "pairing_method": "PIN"
    }
  ],
  "error": null
}
```

Kode `DEVICE_NOT_FOUND` dengan HTTP `404` dipakai bila perangkat tidak ada. Kegagalan penyimpanan revocation dikembalikan sebagai HTTP `500` dengan `COMMAND_FAILED`; Android tidak boleh menghapus credential lokal pada kegagalan ini.

---

## 4. Modul Dashboard & System Monitoring

### A. Snapshot Metrik System
Mengambil data statistik lengkap sistem secara point-in-time.

- **Method / Path:** `GET /api/v1/system/snapshot`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "timestamp": 1710000000,
    "cpu": {
      "usage_percent": 18.5,
      "cores": 16,
      "temp_celsius": 45.2
    },
    "ram": {
      "used_bytes": 12884901888,
      "total_bytes": 68719476736,
      "usage_percent": 18.75
    },
    "gpu": {
      "name": "NVIDIA GeForce RTX 2060",
      "usage_percent": 12.0,
      "memory_used_bytes": 1073741824,
      "memory_total_bytes": 6442450944,
      "temp_celsius": 48.0
    },
    "disk": {
      "used_bytes": 250000000000,
      "total_bytes": 1000000000000,
      "usage_percent": 25.0
    },
    "uptime_seconds": 86400
  },
  "error": null
}
```

---

## 5. Modul Chrome Tab Controller

### A. List Tab Aktif
Mendapatkan daftar seluruh tab Google Chrome yang sedang dibuka.

- **Method / Path:** `GET /api/v1/browser/tabs`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "active_tab_id": "TAB_101",
    "tabs": [
      {
        "id": "TAB_101",
        "index": 1,
        "title": "GitHub - Ubuntu Control Panel",
        "url": "https://github.com",
        "favicon_url": "https://github.githubassets.com/favicons/favicon.png",
        "is_active": true
      },
      {
        "id": "TAB_102",
        "index": 2,
        "title": "YouTube",
        "url": "https://youtube.com",
        "favicon_url": "https://www.youtube.com/s/desktop/favicon.ico",
        "is_active": false
      }
    ]
  },
  "error": null
}
```

---

### B. Aktivasi Tab berdasarkan ID
Berpindah fokus ke tab tertentu berdasarkan ID tab CDP.

- **Method / Path:** `POST /api/v1/browser/tabs/{id}/activate`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "active_tab_id": "TAB_101",
    "message": "Tab activated successfully"
  },
  "error": null
}
```

---

### C. Aktivasi Tab berdasarkan Indeks 1–5
Berpindah fokus ke tab tertentu berdasarkan indeks urutan tab (1, 2, 3, 4, 5).

- **Method / Path:** `POST /api/v1/browser/tabs/index/{index}/activate`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "active_tab_id": "TAB_102",
    "index": 2,
    "message": "Tab index 2 activated successfully"
  },
  "error": null
}
```

---

### D. Navigasi Tab Lainnya (Next, Previous, Close, Reload, New)

| Action | Method / Path | Request Body | Description |
| :--- | :--- | :--- | :--- |
| **Next Tab** | `POST /api/v1/browser/tabs/next` | *None* | Pindah ke tab sebelah kanan. |
| **Prev Tab** | `POST /api/v1/browser/tabs/previous` | *None* | Pindah ke tab sebelah kiri. |
| **Close Tab** | `POST /api/v1/browser/tabs/close-active` | *None* | Menutup tab yang sedang aktif. |
| **Reload Tab** | `POST /api/v1/browser/tabs/reload-active` | *None* | Me-refresh tab yang sedang aktif. |
| **New Tab** | `POST /api/v1/browser/tabs` | `{"url": "https://..."}` (Optional) | Membuka tab baru (default start page jika url kosong). |

---

## 6. Modul Application Launcher

### A. Launch Aplikasi Terdaftar
Memulai aplikasi desktop yang sudah terdaftar dalam allowlist.

- **App ID Terdaftar:** `chrome`, `terminal`, `files`, `system-monitor`.
- **Method / Path:** `POST /api/v1/applications/{appID}/launch`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "app_id": "terminal",
    "status": "launched",
    "pid": 48291
  },
  "error": null
}
```
- **Response Error `403 Forbidden` (Jika App ID tidak di allowlist):**
```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "APP_NOT_ALLOWED",
    "message": "Aplikasi 'custom-script' tidak diizinkan untuk dijalankan."
  }
}
```

---

## 7. Modul Audio & Media Controller

### A. Get Audio Status
Mendapatkan persentase volume master dan status mute saat ini.

- **Method / Path:** `GET /api/v1/audio/status`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "volume_percent": 75,
    "is_muted": false,
    "active_sink": "alsa_output.pci-0000_05_00.6.analog-stereo"
  },
  "error": null
}
```

---

### B. Set Master Volume
Mengatur tingkat volume master (0% hingga 100%).

- **Method / Path:** `POST /api/v1/audio/volume`
- **Auth Required:** Yes
- **Request Body:**
```json
{
  "volume_percent": 50
}
```
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "volume_percent": 50,
    "is_muted": false
  },
  "error": null
}
```

---

### C. Mute / Unmute Toggle
Mengatur status pembungkaman audio (*mute*).

- **Method / Path:** `POST /api/v1/audio/mute`
- **Auth Required:** Yes
- **Request Body:**
```json
{
  "mute": true
}
```
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "volume_percent": 50,
    "is_muted": true
  },
  "error": null
}
```

---

### D. Media Playback Control (MPRIS)
Mengontrol status pemutaran media (Spotify, Chrome YouTube, VLC, Rhythmbox).

- **Method / Path:** `POST /api/v1/media/{action}`
- **Valid Actions:** `play-pause`, `next`, `previous`, `stop`
- **Auth Required:** Yes
- **Response `200 OK`:**
```json
{
  "success": true,
  "data": {
    "player_name": "Spotify",
    "playback_status": "Playing",
    "track": {
      "title": "Starboy",
      "artist": "The Weeknd",
      "album": "Starboy"
    }
  },
  "error": null
}
```

---

## 8. Server-Sent Events (SSE) Specification

Endpoint stream real-time untuk memperbarui metrik UI Android secara kontinu.

- **Method / Path:** `GET /api/v1/events`
- **Auth Required:** Ya (`Authorization: Bearer <token>`; query parameter token dilarang)
- **Headers:** `Accept: text/event-stream`

### Tipe Event SSE:

#### 1. Event `system.metrics`
Dipancarkan setiap 1-2 detik:
```text
event: system.metrics
data: {"timestamp":1710000002,"cpu":{"usage_percent":14.2,"cores":16,"temp_celsius":44.0},"ram":{"used_bytes":12500000000,"total_bytes":68719476736,"usage_percent":18.2},"gpu":{"name":"NVIDIA GeForce RTX 2060","usage_percent":8.0,"memory_used_bytes":1000000000,"memory_total_bytes":6442450944,"temp_celsius":46.0},"disk":{"used_bytes":250000000000,"total_bytes":1000000000000,"usage_percent":25.0},"uptime_seconds":86402}
```

#### 2. Event `browser.status`
Dipancarkan saat terjadi perubahan tab Chrome:
```text
event: browser.status
data: {"active_tab_id":"TAB_102","tabs_count":3}
```

---

## 9. Pemetaan DTO Terstruktur (Kotlin Data Classes & Go Structs)

### A. Generic API Response Wrapper

#### Kotlin (`core/model/ApiResponse.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ApiResponse<T>(
    @SerialName("success") val success: Boolean,
    @SerialName("data") val data: T? = null,
    @SerialName("error") val error: ApiError? = null
)

@Serializable
data class ApiError(
    @SerialName("code") val code: String,
    @SerialName("message") val message: String
)
```

#### Go (`internal/api/handlers/response.go`)
```go
package handlers

type ApiResponse[T any] struct {
	Success bool      `json:"success"`
	Data    *T        `json:"data,omitempty"`
	Error   *ApiError `json:"error,omitempty"`
}

type ApiError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}
```

---

### B. Pairing DTOs

#### Kotlin (`core/model/PairingDto.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PairRequest(
    @SerialName("pin") val pin: String,
    @SerialName("client_name") val clientName: String
)

@Serializable
data class PairResponse(
    @SerialName("auth_token") val authToken: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("paired_at") val pairedAt: Long
)
```

#### Go (`internal/api/handlers/pair_dto.go`)
```go
package handlers

type PairRequest struct {
	PIN        string `json:"pin"`
	ClientName string `json:"client_name"`
}

type PairResponse struct {
	AuthToken string `json:"auth_token"`
	ClientID  string `json:"client_id"`
	PairedAt  int64  `json:"paired_at"`
}
```

---

### C. System Metrics DTOs

#### Kotlin (`core/model/SystemMetricsDto.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SystemMetricsDto(
    @SerialName("timestamp") val timestamp: Long = 0,
    @SerialName("cpu") val cpu: CpuMetricsDto,
    @SerialName("ram") val ram: RamMetricsDto,
    @SerialName("gpu") val gpu: GpuMetricsDto? = null,
    @SerialName("disk") val disk: DiskMetricsDto,
    @SerialName("uptime_seconds") val uptimeSeconds: Long
)

@Serializable
data class CpuMetricsDto(
    @SerialName("usage_percent") val usagePercent: Double,
    @SerialName("cores") val cores: Int,
    @SerialName("temp_celsius") val tempCelsius: Double? = null
)

@Serializable
data class RamMetricsDto(
    @SerialName("used_bytes") val usedBytes: Long,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("usage_percent") val usagePercent: Double
)

@Serializable
data class GpuMetricsDto(
    @SerialName("name") val name: String,
    @SerialName("usage_percent") val usagePercent: Double,
    @SerialName("memory_used_bytes") val memoryUsedBytes: Long,
    @SerialName("memory_total_bytes") val memoryTotalBytes: Long,
    @SerialName("temp_celsius") val tempCelsius: Double? = null
)

@Serializable
data class DiskMetricsDto(
    @SerialName("used_bytes") val usedBytes: Long,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("usage_percent") val usagePercent: Double
)
```

#### Go (`internal/metrics/dto.go`)
```go
package metrics

type SystemMetricsDto struct {
	Timestamp     int64          `json:"timestamp"`
	CPU           CpuMetricsDto  `json:"cpu"`
	RAM           RamMetricsDto  `json:"ram"`
	GPU           *GpuMetricsDto `json:"gpu,omitempty"`
	Disk          DiskMetricsDto `json:"disk"`
	UptimeSeconds int64          `json:"uptime_seconds"`
}

type CpuMetricsDto struct {
	UsagePercent float64  `json:"usage_percent"`
	Cores        int      `json:"cores"`
	TempCelsius  *float64 `json:"temp_celsius,omitempty"`
}

type RamMetricsDto struct {
	UsedBytes    uint64  `json:"used_bytes"`
	TotalBytes   uint64  `json:"total_bytes"`
	UsagePercent float64 `json:"usage_percent"`
}

type GpuMetricsDto struct {
	Name             string   `json:"name"`
	UsagePercent     float64  `json:"usage_percent"`
	MemoryUsedBytes  uint64   `json:"memory_used_bytes"`
	MemoryTotalBytes uint64   `json:"memory_total_bytes"`
	TempCelsius      *float64 `json:"temp_celsius,omitempty"`
}

type DiskMetricsDto struct {
	UsedBytes    uint64  `json:"used_bytes"`
	TotalBytes   uint64  `json:"total_bytes"`
	UsagePercent float64 `json:"usage_percent"`
}
```

---

### D. Chrome Browser DTOs

#### Kotlin (`core/model/BrowserDto.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BrowserStatusDto(
    @SerialName("active_tab_id") val activeTabId: String? = null,
    @SerialName("tabs") val tabs: List<ChromeTabDto> = emptyList()
)

@Serializable
data class ChromeTabDto(
    @SerialName("id") val id: String,
    @SerialName("index") val index: Int,
    @SerialName("title") val title: String,
    @SerialName("url") val url: String,
    @SerialName("favicon_url") val faviconUrl: String? = null,
    @SerialName("is_active") val isActive: Boolean = false
)

@Serializable
data class NewTabRequest(
    @SerialName("url") val url: String? = null
)

@Serializable
data class ActivateTabIndexDto(
    @SerialName("active_tab_id") val activeTabId: String? = null,
    @SerialName("index") val index: Int,
    @SerialName("message") val message: String? = null
)
```

#### Go (`internal/browser/dto.go`)
```go
package browser

type BrowserStatusDto struct {
	ActiveTabID string         `json:"active_tab_id"`
	Tabs        []ChromeTabDto `json:"tabs"`
}

type ChromeTabDto struct {
	ID         string `json:"id"`
	Index      int    `json:"index"`
	Title      string `json:"title"`
	URL        string `json:"url"`
	FaviconURL string `json:"favicon_url,omitempty"`
	IsActive   bool   `json:"is_active"`
}

type NewTabRequest struct {
	URL string `json:"url,omitempty"`
}
```

---

### E. Audio & Media DTOs

#### Kotlin (`core/model/AudioMediaDto.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AudioStatusDto(
    @SerialName("volume_percent") val volumePercent: Int,
    @SerialName("is_muted") val isMuted: Boolean,
    @SerialName("active_sink") val activeSink: String? = null
)

@Serializable
data class SetVolumeRequest(
    @SerialName("volume_percent") val volumePercent: Int
)

@Serializable
data class SetMuteRequest(
    @SerialName("mute") val mute: Boolean
)

@Serializable
data class MediaStatusDto(
    @SerialName("player_name") val playerName: String,
    @SerialName("playback_status") val playbackStatus: String,
    @SerialName("track") val track: TrackDto? = null
)

@Serializable
data class TrackDto(
    @SerialName("title") val title: String,
    @SerialName("artist") val artist: String,
    @SerialName("album") val album: String? = null
)
```

#### Go (`internal/audio/dto.go` & `internal/media/dto.go`)
```go
package audio

type AudioStatusDto struct {
	VolumePercent int    `json:"volume_percent"`
	IsMuted       bool   `json:"is_muted"`
	ActiveSink    string `json:"active_sink,omitempty"`
}

type SetVolumeRequest struct {
	VolumePercent int `json:"volume_percent"`
}

type SetMuteRequest struct {
	Mute bool `json:"mute"`
}

type MediaStatusDto struct {
	PlayerName     string    `json:"player_name"`
	PlaybackStatus string    `json:"playback_status"`
	Track          *TrackDto `json:"track,omitempty"`
}

type TrackDto struct {
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album,omitempty"`
}
```

---

### F. Application Launcher DTOs

#### Kotlin (`core/model/AppLaunchDto.kt`)
```kotlin
package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppLaunchDto(
    @SerialName("app_id") val appId: String,
    @SerialName("status") val status: String,
    @SerialName("pid") val pid: Int
)
```