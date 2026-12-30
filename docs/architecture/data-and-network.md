# Data Persistence, Local Sync & Network Relay

## Module Ego Graph

<!-- GENERATED:EGO_DATA_NETWORK:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the layer overview and the per-feature dependency matrix._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
    mod_core_aisubtitle[":core:aisubtitle"]
    mod_core_domain[":core:domain"]
    mod_core_playback[":core:playback"]
    mod_feature_browser[":feature:browser"]
    mod_feature_downloads[":feature:downloads"]
    mod_feature_history[":feature:history"]
    mod_feature_library[":feature:library"]
    mod_feature_player[":feature:player"]
    mod_feature_playlist[":feature:playlist"]
    mod_feature_remote[":feature:remote"]
    mod_feature_search[":feature:search"]
    mod_feature_settings[":feature:settings"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_core_data[":core:data"]
    mod_core_database[":core:database"]
    mod_core_datastore[":core:datastore"]
    mod_core_network[":core:network"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_common[":core:common"]
    mod_core_model[":core:model"]
  end
  mod_app --> mod_core_data
  mod_app --> mod_core_database
  mod_app --> mod_core_datastore
  mod_core_aisubtitle --> mod_core_data
  mod_core_data -. api .-> mod_core_common
  mod_core_data --> mod_core_database
  mod_core_data --> mod_core_datastore
  mod_core_data -. api .-> mod_core_model
  mod_core_data --> mod_core_network
  mod_core_database --> mod_core_common
  mod_core_database --> mod_core_model
  mod_core_datastore --> mod_core_common
  mod_core_datastore --> mod_core_model
  mod_core_domain --> mod_core_data
  mod_core_network --> mod_core_common
  mod_core_network -. api .-> mod_core_model
  mod_core_playback --> mod_core_data
  mod_feature_browser --> mod_core_data
  mod_feature_downloads --> mod_core_data
  mod_feature_history --> mod_core_data
  mod_feature_library --> mod_core_data
  mod_feature_player --> mod_core_data
  mod_feature_playlist --> mod_core_data
  mod_feature_remote --> mod_core_data
  mod_feature_search --> mod_core_data
  mod_feature_settings --> mod_core_data
```
<!-- GENERATED:EGO_DATA_NETWORK:END -->

## Room Database Schema

<!-- GENERATED:ROOM_SCHEMA:START -->
> Extracted from `GyroDatabase` **v13** (`11` tables).

```mermaid
erDiagram
  browser_bookmarks {
    String url PK
    String title
    String host
    Long createdAtMs
  }
  browser_history {
    String url PK
    String title
    String host
    Long visitedAtMs
  }
  danmaku_binding {
    String mediaUri PK
    Long dandanAnimeId
    String dandanAnimeTitle
    Long dandanEpisodeId
    String dandanEpisodeTitle
    String localXmlUri
    Long timeOffsetMs
    Long updatedAt
  }
  download_tasks {
    String id PK
    String sourceId
    String sourceType
    String path
    Long totalBytes
    Long downloadedBytes
    String status
    String localPath
    String errorMessage
    String etag
    String lastModified
    Long createdAtMs
    Long updatedAtMs
    Long completedAtMs
    String displayName
    String requestHeadersJson
    String credentialHeadersCipher
  }
  favorite_nodes {
    String id PK
    String parentId
    Boolean isFolder
    String title
    String targetUri
    Long createdAtEpochMs
    String identity
  }
  local_playlist {
    String uriString PK
    String displayName
    String folderName
    Long sizeBytes
    Long dateModified
    Int itemCount
  }
  media_item {
    String uri PK
    String source
    Long mediaId
    String displayName
    Long durationMs
    Long sizeBytes
    Int width
    Int height
    Long dateModified
    String folderName
    String folderKey
    String mimeType
    Boolean isVisible
    Long metadataUpdatedAt
  }
  media_sync_state {
    String source PK
    Long lastSyncedAt
    Long lastGeneration
  }
  playback_history {
    String uriString
    Long positionMs
    Long durationMs
    Long updatedAt
    String title
    Int videoWidth
    Int videoHeight
    Boolean isHdr
    Double subtitleDelaySec
    Double audioDelaySec
    Int audioTrackId
    Int subtitleTrackId
    Int secondarySubtitleTrackId
    String externalSubtitlesRaw
    String httpHeadersRaw
    String identity PK
  }
  remote_sources {
    String id PK
    String type
    String name
    String host
    Int port
    String paramsJson
    String username
    String passwordCipher
    Boolean isAnonymous
    String customHeaders
    Long createdAtEpochMs
  }
  skip_profile {
    String scopeKey PK
    Long introStartMs
    Long introEndMs
    Long outroStartMs
    Long outroEndMs
    String source
    Long updatedAt
  }
  favorite_nodes ||--o{ favorite_nodes : "parentId CASCADE"
```
<!-- GENERATED:ROOM_SCHEMA:END -->

## Local MediaStore/SAF Sync & Remote Streaming Topology

<!-- SYMBOLS: core/common/src/main/kotlin/dev/gyro/core/common/time/GyroClock.kt::GyroClock,nowEpochMs,uptimeMs -->
<!-- SYMBOLS: core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultMediaRepository.kt::DefaultMediaRepository,ensureLoaded -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/RemoteRelayServer.kt::RemoteRelayServer,ensureStarted -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/RemoteListingCache.kt::RemoteListingCache -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/openlist/OpenListRangeReader.kt::OpenListRangeReader,streamRange -->
```mermaid
flowchart LR
  Clock["GyroClock (:core:common)"]
  Clock -. "epoch timestamps & TTL" .-> MediaRepo["DefaultMediaRepository"]
  Clock -. "idle timeout" .-> Relay["RemoteRelayServer (127.0.0.1:<port>)"]
  Clock -. "file metadata TTL" .-> OLReader["OpenListRangeReader"]
  Clock -. "directory LRU TTL" .-> Cache["RemoteListingCache"]

  subgraph Local["Local Library SSOT"]
    MediaStore["MediaStore + SAF Providers"] --> MediaRepo --> Room["GyroDatabase (Room v3)"]
    DS["UserSettingsDataStore (JSON, FolderId)"]
  end

  subgraph Remote["Remote Sources (SMB / WebDAV / OpenList)"]
    OLReader --> Relay
    SMB["SmbRangeReader"] --> Relay
    DAV["WebDavRangeReader"] --> Relay
    Relay -->|"http://127.0.0.1/<token>/<path>"| MPV["GyroPlayerEngine (mpv demuxer)"]
  end
```

## DLNA Discovery, LAN Proxy & Subtitles

Full-source DLNA/UPnP casting discovers LAN renderers without Google Play Services or Cling, resolves local or remote media plus companion/external subtitles into LAN-accessible URLs, and issues SOAP `AVTransport` / `RenderingControl` commands. After connecting, it also runs a best-effort `ConnectionManager:GetProtocolInfo` request and exposes the renderer's reported sink formats without blocking playback or rejecting casts.

On Android 17, SSDP discovery and DLNA control require the runtime `ACCESS_LOCAL_NETWORK` permission. The player requests it before opening or rescanning the cast picker; without it the OS blocks LAN traffic and discovery appears to return no devices.

<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/cast/DlnaDiscovery.kt::DlnaDiscovery,discoverDevices -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/cast/DlnaXmlParser.kt::DlnaXmlParser,parseDeviceDescription -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/cast/DlnaControlClient.kt::DlnaControlClient,setMediaAndPlay -->
<!-- SYMBOLS: core/network/src/main/kotlin/dev/gyro/core/network/cast/CastMediaServer.kt::CastMediaServer,startServingSession -->
<!-- SYMBOLS: core/data/src/main/kotlin/dev/gyro/core/data/remote/DefaultCastMediaResolver.kt::DefaultCastMediaResolver,resolveForCast -->
```mermaid
flowchart LR
  Discovery["DlnaDiscovery (multi-interface SSDP M-SEARCH)"] --> Parser["DlnaXmlParser (UPnP device XML)"]
  Parser --> Devices["CastDevice (AVTransport, RenderingControl &amp; ConnectionManager URLs)"]

  Media["Local content:// / file:// or Remote URI"] --> Resolver["DefaultCastMediaResolver"]
  Subs["Companion & External Subtitles (.srt / .ass / .vtt)"] --> Resolver
  Relay["RemoteRelayServer"] --> Resolver

  Resolver -->|"Proxied stream + subtitle"| Server["CastMediaServer (0.0.0.0:<port> HTTP Range)"]
  Resolver -->|"Direct LAN / public HTTP URL"| Soap["DlnaControlClient (SOAP XML)"]
  Server -->|"LAN HTTP video & subtitle URLs"| Soap
  Soap -->|"SetAVTransportURI (DIDL-Lite) / Play / Seek / Volume / GetProtocolInfo"| TV["DLNA MediaRenderer (TV)"]
```
