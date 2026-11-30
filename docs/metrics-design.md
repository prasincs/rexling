# Rexling on-device metrics: design

Status: implemented in round 12 (Kotlin side; `dev.shulhi.rex.metrics`). Section 12 lists where the code differs from this proposal. Scope: `rexling-android` (Kotlin/Compose), with two small additions to
`rexling-network` (Go) and one to `rexling-core` (Rust). Replaces the ad-hoc records written by
`RexStats.kt`, `StartupTrace.kt` and `RexConnection.recordConnectionStats`.

## 1. Goals and non-goals

Goals

- One schema for everything the app measures: versioned, with fixed names, units and enums.
- Answers the round-12 questions (typing/output latency, jank per screen, previous exit reason,
  disconnect cause, "app slow" vs "window throttled", pending connects, Tailscale startup phases).
- Chartable from the JSONL alone: fixed histogram buckets, percentiles derivable, sliceable by build,
  device class, route.
- Cheap: in-memory aggregation, one flush per foreground session, nothing on the main thread except
  a timestamp read and an array increment.
- Private by construction: durations, enums, counts, buckets. The API cannot express a hostname.
- Maps 1:1 onto OpenTelemetry and onto `event name + properties` analytics APIs, without shipping
  either SDK.

Non-goals

- No upload, no backend, no SDK dependency in the default APK. Exporters are an interface only.
- Not a tracer: no spans, no per-keystroke or per-frame records on disk. Perfetto sections
  (`Rexlink.*`, `Rexlet.*`) stay as they are for deep dives.
- Not a crash reporter: only the previous exit *reason* enum, never stack traces or tombstones.
- No cross-device or cross-install identity.

## 2. Decision: internal schema, OTel-shaped

Use an internal schema and a ~400-line Kotlin implementation, but adopt the OTel **data model and
naming** natively so exporters are trivial transforms:

- Dotted lowercase names, namespace `rex.` for everything app-specific; reuse OTel semantic-convention
  keys where one exists (`service.version`, `os.name`, `session.id`, `error.type`,
  `network.transport`). Verify each reused key against the semconv version current at implementation
  time; record that version in `rex.semconv` (section 3.1).
- Units are UCUM strings (`ms`, `s`, `By`, `1`, `{frame}`) and are **not** part of the name
  (`rex.frame.duration`, unit `ms`; never `frame_ms`).
- Three instrument kinds only: counter (monotonic sum, delta per session), histogram (explicit
  buckets, delta per session), event (log record with attributes).
- Attributes are low-cardinality enums, booleans or small bounded integers.

Why not the OTel Android SDK directly: it adds roughly 1-2 MB and a background export pipeline for a
local-only file, its disk format is OTLP protobuf (not greppable, not DuckDB-readable), and its
attribute API accepts arbitrary strings, which is exactly what rule 4 forbids. Why not a
product-analytics SDK: no histograms, uploads by default. The schema below loses nothing when
exported to either.

## 3. Data model

A file is a sequence of JSON lines. Every line has the envelope; `rt` selects the body.

| `rt` | Meaning | Written |
|---|---|---|
| `resource` | Who produced the following records (build, device class). One per process, and repeated as the first line of every new file after rotation. | process start |
| `event` | Something that happened once, with attributes and at most a few numeric fields. | at the next flush (not immediately) |
| `session` | Summary of one foreground session: scalar counters and durations. | session end |
| `hist` | One histogram series (metric + attribute set) for one session. | session end, together with `session` |

### 3.1 Envelope (all records)

| Field | Type | Meaning |
|---|---|---|
| `v` | int | Schema major version. `1`. |
| `rt` | enum | `resource`, `event`, `session`, `hist`. |
| `name` | string | Record/metric name from the catalog (section 4). |
| `t` | int | Wall clock, epoch ms, when the record was closed. |
| `up` | int | ms since process start (`SystemClock.uptimeMillis() - Process.getStartUptimeMillis()`); monotonic, used for ordering and intervals. |
| `seq` | int | Per-process record counter from 0. Gaps mean dropped records. |
| `proc` | string | Process id: 8 random bytes, hex, from `SecureRandom` at process start. Never persisted except as described for `rex.process.exit`. |
| `sess` | string | Session id: 8 random bytes hex, new on each foreground session. Absent on records outside a session. |

Ids are random per process/session, not derived from ANDROID_ID, install time, or anything stable.
There is deliberately **no install id**: the file itself is the device.

Resource body (`rt=resource`, `name=rex.resource`), all values enums/ints unless marked LOCAL:

| Key | Values |
|---|---|
| `service.name` | `rexling-android` |
| `service.version` | versionName (allow-listed string, pattern `[0-9A-Za-z.+-]{1,24}`) |
| `rex.build` | git revision, 10 hex chars |
| `rex.build.type` | `debug`, `release`, `benchmark` |
| `rex.schema.minor` | int; additive revisions of v1 |
| `rex.semconv` | semconv version the reused keys follow, e.g. `1.3x` |
| `os.name` | `android` |
| `android.os.api_level` | int 28..99 |
| `rex.device.form` | `phone`, `foldable`, `tablet`, `chromebook`, `tv`, `other` |
| `rex.device.abi` | `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` (primary of `Build.SUPPORTED_ABIS`) |
| `rex.device.ram_class` | `le3`, `4`, `6`, `8`, `12`, `ge16` (GB, from `MemoryInfo.totalMem`) |
| `rex.device.cores` | int 1..64 |
| `rex.device.refresh_hz` | `60`, `90`, `120`, `144`, `other` (default display, at process start) |
| `rex.device.low_ram` | bool (`ActivityManager.isLowRamDevice`) |
| `device.model.identifier` | LOCAL. `Build.MODEL`, max 32 chars. On disk only; exporters never receive it. |

Form factor: `chromebook` if `hasSystemFeature("org.chromium.arc")` or
`"org.chromium.arc.device_management"`; else `tv` if leanback; else `foldable` if
`android.hardware.sensor.hinge_angle`; else `tablet` if `smallestScreenWidthDp >= 600`; else `phone`.

```json
{"v":1,"rt":"resource","name":"rex.resource","t":1796000000000,"up":41,"seq":0,"proc":"9f2c41d07ab3e615",
 "res":{"service.name":"rexling-android","service.version":"0.12.0","rex.build":"357d67c0aa","rex.build.type":"release",
 "rex.schema.minor":0,"rex.semconv":"1.3x","os.name":"android","android.os.api_level":35,"rex.device.form":"chromebook",
 "rex.device.abi":"x86_64","rex.device.ram_class":"8","rex.device.cores":8,"rex.device.refresh_hz":"60",
 "rex.device.low_ram":false,"device.model.identifier":"(local)"}}
```

### 3.2 Event

Body: `a` (attributes: enum/bool/small int) and `m` (measurements: numeric, unit given by the
catalog). Keeping them apart makes the OTel and analytics mappings mechanical.

```json
{"v":1,"rt":"event","name":"rex.connection.attempt","t":1796000004210,"up":4251,"seq":7,"proc":"9f2c41d07ab3e615","sess":"0b7e55a1c2d39f48",
 "a":{"rex.connect.type":"reconnect","rex.route":"builtin","rex.connect.outcome":"ok","rex.connect.from":"reconnecting",
      "rex.device.interactive":true,"rex.device.doze":false,"rex.device.power_save":false,"rex.app.foreground":true},
 "m":{"duration":1840}}
```

### 3.3 Session summary

One per foreground session (`MainActivity.onStart` to `onStop`, ignoring configuration changes).
`a` describes how it ended; `c` holds counters (delta for this session); `d` holds durations in ms.

```json
{"v":1,"rt":"session","name":"rex.session","t":1796000900000,"up":900412,"seq":31,"proc":"9f2c41d07ab3e615","sess":"0b7e55a1c2d39f48",
 "a":{"rex.session.end":"background","rex.session.index":2,"rex.session.partial":false},
 "d":{"rex.session.duration":612400,"rex.window.time.top_focused":401200,"rex.window.time.resumed_unfocused":8200,
      "rex.window.time.visible_not_resumed":203000,"rex.connection.connected_time":598000},
 "c":{"rex.input.keys":1840,"rex.input.echo.unmatched":12,"rex.output.updates":9120,"rex.output.frames_presented":7005,
      "rex.frame.count":20110,"rex.frame.slow":212,"rex.frame.frozen":1,"rex.frame.throttled":198,
      "rex.connection.closes":1,"rex.connection.attempts":2,"rex.main.stalls":0,"rex.metrics.dropped":0}}
```

### 3.4 Histogram series

One line per (metric, attribute set) with at least one sample. Buckets are sparse `[index,count]`
pairs into a named, immutable layout (section 4.1). `sum/min/max` are exact.

```json
{"v":1,"rt":"hist","name":"rex.frame.interval","t":1796000900000,"up":900412,"seq":34,"proc":"9f2c41d07ab3e615","sess":"0b7e55a1c2d39f48",
 "unit":"ms","layout":"ms_fine_v1","a":{"rex.screen":"terminal","rex.window.state":"visible_not_resumed"},
 "n":203,"sum":203460,"min":16,"max":1012,"b":[[5,3],[6,2],[17,198]]}
```

## 4. Catalog

### 4.1 Bucket layouts (explicit, immutable; a change means a new layout id)

Bucket `i` counts samples `x` with `bound[i-1] < x <= bound[i]` (OTel explicit-bucket convention);
the last bucket is overflow. Values are integer ms.

| Layout | Upper bounds (ms) | Use |
|---|---|---|
| `ms_fine_v1` | 1, 2, 4, 6, 8, 12, 16, 20, 24, 33, 50, 67, 100, 150, 250, 400, 700, 1000, 1500, 2500, 5000, +inf (22 buckets) | frames, input/output latency. 16/33/50/67 sit on 60 Hz frame multiples; 8 on 120 Hz; 700 is the frozen-frame line; 1000 catches the 1 Hz throttle. |
| `ms_coarse_v1` | 50, 100, 200, 350, 500, 750, 1000, 1500, 2000, 3000, 5000, 7500, 10000, 15000, 20000, 30000, 60000, +inf (18 buckets) | connects, startup phases |
| `s_long_v1` | 1, 5, 15, 60, 300, 900, 3600, 14400, 43200, +inf seconds (10 buckets) | connection lifetime, time since previous exit |

Percentiles: linear interpolation inside the bucket holding the target rank, clamped to `min`/`max`.
Worst-case error is one bucket width (for `ms_fine_v1`, at most 4 ms below 24 ms). Explicit rather
than OTel exponential buckets because the boundaries that matter (frame deadlines) are not powers of
a base, and explicit layouts merge by plain addition in SQL.

### 4.2 Shared attribute enums

| Attribute | Allowed values |
|---|---|
| `rex.route` | `phone`, `builtin`, `unknown` |
| `rex.screen` | `terminal`, `switcher`, `all_panes`, `servers`, `settings`, `sheet_other`, `launch` |
| `rex.window.state` | `top_focused` (resumed, top-resumed, has window focus), `resumed_unfocused` (resumed but focus lost: dialog, IME picker, another freeform window focused), `visible_not_resumed` (started but paused: multi-window, covered on ChromeOS), `hidden` |
| `rex.connect.type` | `connect`, `reconnect` |
| `rex.connect.outcome` | `ok`, `error`, `pending`, `cancelled` |
| `rex.connect.from` | `idle`, `connecting`, `reconnecting`, `paused`, `error`, `other` |
| `error.type` | `none`, `timeout`, `refused`, `dns`, `unreachable`, `tailscale`, `auth`, `tls`, `dropped`, `other` (today's `RexStats.errorClass`) |
| `rex.disconnect.cause` | `user`, `app_paused`, `network_lost`, `network_changed`, `keepalive_timeout`, `peer_reset`, `peer_eof`, `server_restart`, `tailscale_down`, `auth_revoked`, `tls`, `protocol`, `unknown` |
| `rex.launch.type` | `first_after_update`, `cold` |
| `rex.latency.phase` | `decode`, `queue`, `draw`, `total` |
| `rex.input.kind` | `key`, `paste` (never which key) |
| `rex.exit.reason` | `exit_self`, `signaled`, `low_memory`, `crash`, `crash_native`, `anr`, `initialization_failure`, `permission_change`, `excessive_resource_usage`, `user_requested`, `user_stopped`, `dependency_died`, `freezer`, `package_state_change`, `package_updated`, `other`, `unknown`, `unavailable` (API < 30 or no record) |
| `rex.exit.importance` | `foreground`, `visible`, `service`, `cached`, `other` |
| `rex.tailscale.state_cache` | `hit` (persisted node state and netmap usable), `miss`, `unknown` |
| `rex.tailscale.login` | `cached`, `interactive`, `needs_login`, `failed` |
| `rex.session.end` | `background`, `process_death` (recovered from checkpoint), `finish` |
| device flags | `rex.device.interactive`, `rex.device.doze`, `rex.device.power_save`, `rex.app.foreground`: bool (today's `RexStats.device()`) |

### 4.3 Metrics and events

Types: E = event, C = counter (in `session.c`), D = duration sum (in `session.d`), H = histogram, S = session summary record.

| Name | Type | Unit | Attributes | Layout | Measured at | Answers |
|---|---|---|---|---|---|---|
| `rex.app.launch` | E | ms | `rex.launch.type`, device flags; `m`: `first_frame`, `first_connected`, `network_ready`, `tailscale_running`, `stalls`, `stall_total`, `stall_max`; `sections` map of catalogued section ids to ms | - | `StartupTrace.watchMainThread` end of 20 s window | launch record (existing) |
| `rex.process.exit` | E | s | `rex.exit.reason`, `rex.exit.importance`; `m`: `age` (s since that exit), `prev_proc` (LOCAL link, see below) | - | `RexApplication.onCreate`, off-main, `ActivityManager.getHistoricalProcessExitReasons(null,0,1)` | previous process exit reason |
| `rex.connection.attempt` | E | ms | `rex.connect.type`, `rex.route`, `rex.connect.outcome`, `rex.connect.from`, `error.type`, device flags; `m.duration` | - | `RexConnection.recordConnectionStats`; `pending` emitted at session end and at launch-window end for attempts still open | connect time; pending/blocked connects |
| `rex.connection.attempt.duration` | H | ms | `rex.connect.type`, `rex.route`, `rex.connect.outcome` | `ms_coarse_v1` | same | connect-time distribution |
| `rex.connection.close` | E | s | `rex.disconnect.cause`, `error.type`, `rex.route`, `rex.window.state`, device flags; `m.lifetime` | - | `RexConnection.recordConnectionStats` (`previous=="connected"` branch) | disconnect reason sub-class |
| `rex.connection.lifetime` | H | s | `rex.route`, `rex.disconnect.cause` | `s_long_v1` | same | how long links survive, by cause |
| `rex.tailscale.startup` | E | ms | `rex.tailscale.state_cache`, `rex.tailscale.login`; `m`: `start` (tsnet `Start()`), `state_loaded`, `control_login`, `netmap`, `running` (offsets from Start begin) | - | Go: `tailServer()` plus an IPN-bus watcher in `rexling-network/main.go`, surfaced as `status()["startup"]`; Kotlin: `NetworkSettings` status poll, emitted once when `running` is set or at window end | Tailscale built-in startup phases |
| `rex.input.echo.latency` | H | ms | `rex.screen` (always `terminal` today), `rex.route`, `rex.input.kind` | `ms_fine_v1` | start: `RexConnection.type()` / `paste()`; end: frame commit of the first frame presented after the first update that follows the input (section 4.4) | typing latency |
| `rex.input.keys` | C | 1 | - | - | `RexConnection.type()` | denominators |
| `rex.input.echo.unmatched` | C | 1 | - | - | input with no update within 2 s (non-echoing key, or stall) | validity of the latency histogram |
| `rex.output.latency` | H | ms | `rex.latency.phase`, `rex.route` | `ms_fine_v1` | `decode`: around `decoder.decodeUpdate` in the poll loop; `queue`: `awaitUpdate` return to `displayFrames` present callback; `draw`: `TerminalView.onDraw` duration; `total`: `awaitUpdate` return to frame commit, for the **oldest** update coalesced into the frame | output-to-screen latency |
| `rex.output.updates` / `rex.output.frames_presented` | C | 1 | - | - | poll loop / `displayFrames` present callback | coalescing ratio |
| `rex.frame.duration` | H | ms | `rex.screen`, `rex.window.state` | `ms_fine_v1` | `Window.OnFrameMetricsAvailableListener` on a background `HandlerThread`, `FrameMetrics.TOTAL_DURATION`, registered in `MainActivity.onCreate` | jank per screen |
| `rex.frame.interval` | H | ms | `rex.screen`, `rex.window.state` | `ms_fine_v1` | same listener, delta of `INTRINSIC_VSYNC_TIMESTAMP` between consecutive frames, only while the previous frame requested another (see 4.5) | frame cadence: app slow vs throttled |
| `rex.frame.count` / `.slow` / `.frozen` | C | {frame} | (totals in `session.c`; per-screen split derivable from the histogram) | - | same; slow = `TOTAL_DURATION > DEADLINE` (API 31+) else `> 1.5 x` refresh period; frozen = `> 700 ms` | jank rate |
| `rex.frame.throttled` | C | {frame} | - | - | interval >= 900 ms **and** duration <= 50 ms while continuous drawing was requested | ChromeOS occluded-window throttling |
| `rex.window.time.<state>` | D | ms | one key per `rex.window.state` | - | state machine fed by `MainActivity.onStart/onStop/onResume/onPause`, `onWindowFocusChanged` (already forwarded to `RexModel.windowFocusChanged`), `onTopResumedActivityChanged` (API 29+) | exposure for every per-state rate |
| `rex.main.stalls` (+ `rex.main.stall.duration` H) | C / H | 1 / ms | `rex.window.state` | `ms_fine_v1` | existing watchdog, kept to the launch window; in-session stalls come from frozen frames | main-thread blocks |
| `rex.session` | S | ms | `rex.session.end`, `rex.session.index`, `rex.session.partial` | - | `Session.end()` | one summary per foreground session |
| `rex.metrics.dropped` | C | 1 | - | - | `Metrics` (series cap, validation failures, queue overflow) | trust in the data |

`rex.app.launch.sections`: today's free-form `s:<name>` / `m:<name>` keys become a closed enum
(`StartupSection`): `load_library`, `native_create`, `fonts_preload`, `tiles_preload`,
`port_forwards_init`, `network_init`, `network_migrate_keys`, `network_interfaces`,
`network_configure`, `launch_reveal`, `model_init`, `terminal_fonts`. `ts:<BackendState>` becomes
the `rex.tailscale.startup` event. `stall_top` (an R8-obfuscated `Class.method`) is kept as a LOCAL
field `rex.stall.top_frame`, restricted to `[A-Za-z0-9_.$]{1,96}`; it never reaches an exporter.

`prev_proc`: on API 30+ the app calls `ActivityManager.setProcessStateSummary(procIdBytes)` at
start; the next process reads it from `ApplicationExitInfo.getProcessStateSummary()`. This links an
exit reason to the dead process's records in the same local file and nothing else. LOCAL tier.
`ApplicationExitInfo.getDescription()` is never read (free-form text).

### 4.4 Latency measurement

All timestamps are `System.nanoTime()` longs; nothing is allocated per sample.

- Input: `type()` pushes `tSend` into a fixed ring of 8 longs (drop oldest; overflow counts in
  `rex.metrics.dropped`). When the poll loop sees the next `TerminalUpdate.Full` for the selected
  block, every pending `tSend` older than that update is attached to it. When the frame carrying
  that update (or a later one that superseded it in `LatestDisplayFrame`) commits, record
  `commit - tSend` for each. Pending entries older than 2 s are dropped into
  `rex.input.echo.unmatched`. This is "input to next paint", not a content-matched echo: content is
  never inspected. Server-side work and network RTT are included by design; that is what the user
  feels. The `rex.output.latency` phases isolate the on-device share.
- Output: `DisplayFrame` gains `receivedNs` (set where `awaitUpdate` returns) and keeps the
  **oldest** value when `LatestDisplayFrame.offer` replaces an unpresented frame.
- Frame commit: `TerminalView.onDraw` stores the pending frame's timestamps in a single volatile
  slot. The FrameMetrics listener (already running off-main) closes the slot with
  `INTRINSIC_VSYNC_TIMESTAMP + TOTAL_DURATION` of the first frame whose vsync is at or after the
  draw. No main-thread callback is added. Recorded on every frame only as two array increments.

### 4.5 "App slow" vs "window throttled"

Three independent signals, all cheap:

1. `rex.frame.interval` split by `rex.window.state`. A healthy focused terminal shows mass at 8-16 ms
   during output; a throttled ChromeOS window shows a spike in the `(700,1000]`/`(1000,1500]`
   buckets under `visible_not_resumed` or `resumed_unfocused`.
2. `rex.frame.duration` for the same frames. Throttling: long interval, **short** duration. App
   slowness: long duration. `rex.frame.throttled` counts the first case directly.
3. `rex.window.time.<state>` gives exposure, so rates are per minute in that state.

Intervals are only recorded when the app wanted a frame (cursor blink timer armed, a
`displayFrames` offer outstanding, or an animation running), so an idle terminal does not look
throttled. Latency samples also carry no state split; instead `rex.output.latency{phase=queue}`
inflates when vsync callbacks are withheld, which is the confirming signal.

## 5. Mapping

### 5.1 OpenTelemetry

| Rexling | OTel |
|---|---|
| `resource` record `res` | `Resource` attributes, verbatim keys. LOCAL keys dropped. |
| `proc` | resource attr `service.instance.id` |
| `sess` | attribute `session.id` on every data point / log record |
| `event` | `LogRecord` with `event.name = name`, `time_unix_nano = t`, `attributes = a`, numeric `m.*` as attributes `name + "." + key` (e.g. `rex.connection.attempt.duration`), severity INFO |
| `hist` | `Histogram` data point: `explicit_bounds` from layout, `bucket_counts` densified, `count=n`, `sum`, `min`, `max`, `attributes=a`, `unit` as is, temporality **DELTA**, `start_time = session start`, `time = t` |
| `session.c[k]` | `Sum` data point, monotonic, DELTA, unit `1` or `{frame}`, name `k` |
| `session.d[k]` | `Sum` data point, monotonic, DELTA, unit `ms`; `rex.window.time.<state>` becomes `rex.window.time` with attribute `rex.window.state` |
| `session` itself | `LogRecord` `event.name=rex.session` with `a` (for session counting) |
| instrumentation scope | name `dev.shulhi.rex.metrics`, version `v.minor` |

Delta temporality is the natural fit (each session is a closed interval); a Prometheus-bound
collector converts with the `deltatocumulative` processor.

### 5.2 Product analytics (PostHog / Firebase / Amplitude)

| Rexling | Analytics call |
|---|---|
| `event` | `capture(name', props)` where `name'` replaces `.` with `_` (Firebase: max 40 chars, checked by a unit test over the catalog); props = `a` plus `m` keys suffixed with the unit (`duration_ms`) |
| `session` + its `hist` lines | one `rex_session` event: `a`, `c`, `d` flattened, plus derived props per histogram series group: `<metric>_p50`, `_p95`, `_max`, `_n` for a fixed short list (echo latency, output total, frame duration on `terminal`), keeping under Firebase's 25-parameter limit |
| `resource` | super-properties / user-properties set once per process (enums only) |
| `sess`, `proc` | props `session_id`, `process_id`; the exporter must **not** call `identify()` and must disable the SDK's own device id / advertising id collection |

Raw histograms do not survive this path; percentiles per session do, and that is what these tools
chart well.

## 6. Kotlin API sketch

New package `dev.shulhi.rex.metrics`. No dependencies beyond `org.json` (already used).

```kotlin
/** Every attribute value is an enum with a fixed wire string. There is no String overload. */
interface Wire { val wire: String }
enum class Route(override val wire: String): Wire { PHONE("phone"), BUILTIN("builtin"), UNKNOWN("unknown") }
enum class Screen(override val wire: String): Wire { TERMINAL("terminal"), SWITCHER("switcher") /* ... */ }

enum class Tier { PUBLIC, LOCAL }
sealed class Key(val name: String, val tier: Tier)
class EnumKey<E>(name: String, tier: Tier = Tier.PUBLIC): Key(name, tier) where E: Enum<E>, E: Wire
class BoolKey(name: String): Key(name, Tier.PUBLIC)
class IntKey(name: String, val range: IntRange): Key(name, Tier.PUBLIC)   // clamped, small

/** Immutable, interned attribute set; build once per call site, not per sample. */
class Attrs private constructor(/* sorted key/value pairs */) {
    class Builder { fun <E> put(k: EnumKey<E>, v: E): Builder where E: Enum<E>, E: Wire; fun put(k: BoolKey, v: Boolean): Builder; fun put(k: IntKey, v: Int): Builder; fun build(): Attrs }
    companion object { val NONE: Attrs }
}

enum class Layout(val id: String, val bounds: LongArray) { MS_FINE("ms_fine_v1", /*...*/), MS_COARSE("ms_coarse_v1", /*...*/), S_LONG("s_long_v1", /*...*/) }
enum class MetricUnit(val ucum: String) { MS("ms"), S("s"), ONE("1"), FRAME("{frame}"), BYTE("By") }

class Histogram internal constructor(val name: String, val unit: MetricUnit, val layout: Layout, val keys: Set<Key>) {
    fun record(value: Long, attrs: Attrs = Attrs.NONE)          // binary search + AtomicLongArray increment
    fun series(attrs: Attrs): Series                             // pre-resolved handle for hot paths
    interface Series { fun record(value: Long) }
}
class Counter internal constructor(val name: String, val unit: MetricUnit) { fun add(n: Long = 1) }
class EventDef internal constructor(val name: String, val keys: Set<Key>, val measures: Set<String>) {
    fun emit(attrs: Attrs, vararg measures: Pair<String, Long>)
}

/** The only place instruments are declared. The catalog table in this doc is generated from it. */
object Catalog {
    val frameDuration = Histogram("rex.frame.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCREEN, Keys.WINDOW_STATE))
    val inputEchoLatency = Histogram("rex.input.echo.latency", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCREEN, Keys.ROUTE, Keys.INPUT_KIND))
    val connectionAttempt = EventDef("rex.connection.attempt", setOf(Keys.CONNECT_TYPE, Keys.ROUTE, Keys.OUTCOME /*...*/), setOf("duration"))
    val inputKeys = Counter("rex.input.keys", MetricUnit.ONE)
    // ...
}

object Metrics {
    fun init(app: Context)                      // resource, proc id, recover checkpoint, exit info; all on the writer thread
    fun sessionStart(); fun sessionEnd(reason: SessionEnd)       // called from MainActivity.onStart / onStop
    fun windowState(state: WindowState)         // drives rex.window.time.* and the attr on frame series
    fun screen(screen: Screen)
    fun addExporter(exporter: Exporter)         // none registered by default
}

/** Receives closed records after they are written to disk; LOCAL keys already removed. */
interface Exporter {
    fun resource(resource: ResourceRecord)
    fun export(batch: List<Record>)             // Record = Event | SessionSummary | HistogramPoint, immutable
    fun shutdown()
}
```

Internals: `Session` owns the live series map (`ConcurrentHashMap<SeriesKey, AtomicLongArray>`,
capped at 128 series; overflow increments `rex.metrics.dropped`), counters (`AtomicLongArray` indexed
by catalog ordinal) and a bounded event queue (64 events per session; beyond that, events are counted,
not stored). `sessionEnd` swaps in a fresh `Session` and hands the old one to the existing
`rex-stats` single-thread MIN-priority executor for serialization.

### 6.1 Migration of existing records

| Today | Becomes | Notes |
|---|---|---|
| `RexStats.record("launch", ...)` from `StartupTrace` | `Catalog.launch.emit(...)` -> `rex.app.launch` | `s:`/`m:` keys -> `StartupSection` enum ids; `launch` -> `rex.launch.type`; `device{}` -> flat device flags |
| `ts:<BackendState>`, `ts_built_in` | `rex.tailscale.startup` | offsets from Go, not from 100 ms status polling |
| `stalls`, `stall_ms`, `stall_max_ms`, `stall_top` | `m.stalls`, `m.stall_total`, `m.stall_max`, LOCAL `rex.stall.top_frame` | |
| `connect` (`type`, `ms`, `route`, `from`) | `rex.connection.attempt` outcome `ok` + histogram | `ms=-1` sentinel removed: unknown start means no sample, counted in `dropped` |
| `connect_error` | `rex.connection.attempt` outcome `error` | |
| `disconnect` (`to`, `error`) | `rex.connection.close` | `to` dropped (it was the next phase, not a cause); adds `rex.disconnect.cause`, lifetime |
| `kind`, `t`, `build` | `name`, `t`, resource `rex.build` | |
| `RexStats.device()` | `DeviceFlags.snapshot(): Attrs` | same four booleans |
| `RexStats.errorClass(msg)` | `ErrorType.classify(msg): ErrorType` | interim; target is a typed code from core (section 10) |
| logcat tag `RexStats` | unchanged tag, same JSON lines, debug builds only | release builds stop echoing to logcat |

Order of work: (1) add `metrics` package and route the three existing records through it, so file
content changes format once; (2) session + window state + frame listener; (3) latency probes;
(4) exit info; (5) Go startup phases and Rust disconnect code. `RexStats` shrinks to a thin facade
and is deleted after step 1 lands.

## 7. On-disk format, rotation, retrieval

- Directory unchanged: `Android/data/dev.shulhi.rex/files/rexstats/` (falls back to `filesDir`).
- Active file `metrics.jsonl`; rotate at 512 KiB to `metrics.1.jsonl` .. `metrics.3.jsonl`
  (oldest deleted). Hard bound 2 MiB. Each new file starts with the current `resource` line.
  Legacy `stats.jsonl` / `stats.1.jsonl` are left in place and deleted after 30 days.
- A flush is one `FileOutputStream` append of all lines for the session (`resource` if first,
  events, `session`, `hist` lines), then `fd.sync()`. Typical session: 15-40 lines, 3-8 KiB, so the
  files hold on the order of 300-600 sessions.
- Process death: while a session is open and dirty, a checkpoint `session.partial.json` (same lines,
  `rex.session.partial=true`) is rewritten every 60 s via temp file + rename. At next start, if it
  exists, it is appended with `rex.session.end=process_death` and deleted. `onStop` flushes
  immediately, which covers the common "backgrounded, then killed" path without the checkpoint.
- Retrieval: `adb pull /sdcard/Android/data/dev.shulhi.rex/files/rexstats/ ./rexstats/`
  (ChromeOS: same path via `adb` over the Linux container, or the Files app under
  Play files > Android > data). Debug builds also get an "Export metrics" share action; nothing is
  sent anywhere by the app itself.
- Reader tolerance: lines without `v` are legacy v0 and mapped by the script (section 6.1 table);
  unknown `rt`, names, attribute keys and enum values are kept as-is and never fail a load.

### 7.1 Charting script

`rexling-android/tools/metrics/chart.py` (new; Python + DuckDB + matplotlib, run on the developer
machine, never shipped). Outline:

```python
con.sql("create view raw as select * from read_json_auto('rexstats/metrics*.jsonl', union_by_name=true, ignore_errors=true)")
# res:   one row per proc (resource attrs)          -> join key proc
# ev:    rt='event'  with a.*, m.*                  -> joined to res
# ses:   rt='session' with a.*, c.*, d.*
# h:     rt='hist' unnested to (proc, sess, name, layout, attrs..., bucket, count) joined to
#        a layouts(layout, bucket, lo, hi) table built from the constants in section 4.1
# pct(name, q, group by ...): sum counts per bucket over the group, cumulative sum, pick the bucket
#        where cum >= q*n, interpolate between lo and hi; implemented once as a DuckDB macro
```

Charts (each is one query plus one plot; default grouping key in brackets):

| # | Chart | Query shape |
|---|---|---|
| 1 | Typing latency p50/p95 per build [route] | `h` where `name='rex.input.echo.latency'`, sum buckets by `rex.build, rex.route`, `pct(0.5)`, `pct(0.95)`; line chart ordered by first-seen time of each build |
| 2 | Typing latency distribution, current build vs previous | same series, summed buckets normalized to fractions; overlaid step histogram on the `ms_fine_v1` axis |
| 3 | Output-to-screen latency stacked by phase | `name='rex.output.latency'`, per build: mean (`sum/n`) of `decode`, `queue`, `draw` stacked, with `total` p95 as a line |
| 4 | Jank rate per screen | `name='rex.frame.duration'` where `rex.window.state='top_focused'`: fraction of counts in buckets above 16 ms (60 Hz) or 8 ms (120 Hz, via `rex.device.refresh_hz`) and above 700 ms, by `rex.screen` x build; grouped bars |
| 5 | Frame cadence by window state (the ChromeOS question) | `name='rex.frame.interval'`, buckets summed by `rex.window.state` x `rex.device.form`; heatmap, rows = state, columns = bucket; plus `c['rex.frame.throttled'] / d['rex.window.time.<state>']` per minute |
| 6 | Connect time p50/p95 by route and type | `name='rex.connection.attempt.duration'` where outcome `ok`, by `rex.route, rex.connect.type, rex.build`; plus bar of outcome mix (`ok/error/pending/cancelled`) from `ev` counts |
| 7 | Disconnects per connected hour by cause | `ev` where `name='rex.connection.close'` count by `rex.disconnect.cause`, divided by `sum(d['rex.connection.connected_time'])/3.6e6` from `ses`; stacked bars per build, faceted by `rex.device.doze` / `rex.window.state` |
| 8 | Launch timeline | `ev` where `name='rex.app.launch'`: median and p90 of `first_frame`, `network_ready`, `tailscale_running`, `first_connected` per build and `rex.launch.type`; horizontal waterfall |
| 9 | Tailscale built-in startup phases | `ev` where `name='rex.tailscale.startup'`: median `start`, `state_loaded`, `control_login`, `netmap`, `running` split by `rex.tailscale.state_cache`; stacked horizontal bars (hit vs miss) |
| 10 | Previous exit reasons | `ev` where `name='rex.process.exit'`: count by `rex.exit.reason` x `rex.exit.importance` per build; stacked bars; joined via `prev_proc` to the dead process's last `rex.session.end` to show how many sessions were lost |
| 11 | Pending connects | `ev` where `rex.connect.outcome='pending'`: count and `m.duration` split by `rex.device.interactive`, `rex.device.doze`, `rex.app.foreground` |

All grouping columns are resource or attribute enums, so every chart is a time series by build
(x = build in first-seen order) and can be faceted by `rex.device.form` or `rex.route` unchanged.

## 8. Privacy enforcement

Rule: durations, enums, counts, buckets. No hosts, IPs, tailnet names, keys, usernames, server
names, terminal content, key codes. Nothing leaves the device by default.

Enforced in layers, strongest first:

1. **Types.** `Attrs.Builder.put` accepts only `EnumKey<E: Wire>`, `BoolKey`, `IntKey` (clamped to
   its declared range). There is no `put(String, String)`, and `EventDef.emit` takes only `Long`
   measurements. Passing `value.endpoint` or an error message does not compile.
2. **Closed catalog.** Instruments can only be constructed inside `Catalog` (internal constructors).
   Each declares its permitted keys; `record`/`emit` with an undeclared key is dropped and counted.
3. **Allow-listed strings.** Exactly four string-valued fields exist, each with a regex and length
   cap checked at write time: `service.version`, `rex.build`, `device.model.identifier` (LOCAL),
   `rex.stall.top_frame` (LOCAL). They are written by `Resource.kt` / `StartupTrace` only.
4. **Tiers.** LOCAL fields are removed before any `Exporter` sees a record; the exporter API has no
   access to the file or to raw records.
5. **Tests.** A unit test walks `Catalog` and every `Wire` enum: names match
   `^[a-z][a-z0-9_.]{2,62}$`, wire values match `^[a-z0-9_]{1,32}$`, analytics name mapping fits 40
   chars. A second test serializes a synthetic session and asserts every JSON string value is a
   catalog name, a wire value, a layout id, a 16-hex id, or passes one of the four regexes. A grep
   check in CI forbids `JSONObject` and `Log.` in the `metrics` package outside the serializer.
6. **Error classification** happens before the metrics boundary (`ErrorType.classify`), so messages
   that may name a host never enter the package.
7. **No exporter in the default build.** `Metrics.addExporter` has no caller in `main`; an exporter
   lives in its own Gradle module/flavor, requires an explicit in-app opt-in (default off, stored
   per install), and a visible "what is sent" screen fed by the same catalog.
8. Go and Rust contribute numbers and enum codes only (`status()["startup"]` holds integers and two
   enum strings validated against the Kotlin enum; unknown values become `unknown`).

Ids: `proc` and `sess` are fresh random values, never reused, never derived from device state, so
exported sessions from one install are not linkable across processes.

## 9. Overhead budget

| Path | Cost | Thread |
|---|---|---|
| Histogram record via pre-resolved `Series` | bucket search over <= 22 longs + 3 atomic ops, about 30-60 ns | caller |
| Per keystroke | 1 `nanoTime`, 1 ring write, 1 counter add; < 100 ns, no allocation, no I/O | main |
| Per terminal update | 1 `nanoTime`, 1 field write; decode timing is 2 `nanoTime` calls | IO poll thread |
| Per frame | FrameMetrics callback: 2 histogram records + counters, about 1 microsecond; at 120 Hz about 0.012% of one core | `rex-frame-metrics` HandlerThread |
| Per draw | 1 volatile write in `onDraw` | main |
| Window state change | 1 `uptimeMillis` + 2 adds | main |
| Session end | serialize 15-40 lines (about 0.5-2 ms), one 3-8 KiB append + fsync | `rex-stats` (MIN priority) |
| Checkpoint | same serialization every 60 s while foreground and dirty | `rex-stats` |
| Process start | resource build, exit-info query (binder call, 1-5 ms), checkpoint recovery | `rex-stats`, not main |

Memory: 128 series x (22 longs + header) is under 32 KiB worst case, typically under 6 KiB; event
queue under 16 KiB. Disk: 2 MiB cap. Battery: no timers except the 60 s checkpoint, which is
cancelled in `onStop`. Main-thread budget for the whole feature: under 1 microsecond per frame.
FrameMetrics listener registration itself makes the framework copy frame stats per frame (a few
hundred ns on the render thread); verify with the existing `benchmark` module before and after.

## 10. Versioning and evolution

- `v` is the major version. It changes only when an existing record's meaning changes; readers
  dispatch on it. `rex.schema.minor` increments for additive changes and is informational.
- Additive, no major bump: new metric or event, new attribute key on an event, new enum value, new
  layout id. Readers must tolerate unknown names, keys and values (chart script maps unknown enum
  values to themselves and shows them).
- Never: rename a metric, reuse a retired name, change a unit, change a layout's bounds, change what
  an enum value means. Instead add a new name (or layout id `_v2`) and retire the old one. Histogram
  merges are valid only within one layout id; the script refuses to mix them and can rebucket both to
  the coarser common bounds.
- Adding an attribute to a histogram splits series, so it requires a new metric name unless the old
  series is exactly the sum over the new attribute (then document it and keep the name).
- Naming rules: `rex.<area>.<thing>[.<aspect>]`; lowercase, `a-z0-9_` segments, max 63 chars; no
  units, no build or device names in metric names; counters are plural nouns or `.count`; durations
  end in `.duration`, `.latency`, `.lifetime` or `.time`; booleans are adjectives.
- Deprecation: mark in `Catalog` with `@Retired(since = minor)`, keep emitting for one release,
  then remove; the name stays in a `retired` list so the uniqueness test keeps it reserved.
- This document's catalog tables are generated from `Catalog` by a unit test (`--update` to rewrite),
  so code and doc cannot drift.

## 11. Open questions

1. **Typed disconnect cause.** `rex.disconnect.cause` needs a code from `rexling-core` (and the Go
   dialer) in `AppState`, next to `error`. Until then Kotlin can only derive `user`, `app_paused`,
   `network_lost`/`network_changed` (from `RexConnection.networkChanged` timing) and falls back to
   `unknown` + `error.type`. Is a `closeCode` field in the update protocol acceptable?
2. **Tailscale phases.** Does the pinned tsnet version expose enough on the IPN bus to separate
   control login from first netmap, and to detect a usable cached netmap? If not, `state_cache` is
   inferred (`hit` when `Running` is reached before any control round-trip completes).
3. **Occlusion on ChromeOS.** `visible_not_resumed` vs `resumed_unfocused` is a proxy; ARC may
   throttle a resumed, focused-but-covered window. If chart 5 shows 1 Hz intervals under
   `top_focused`, add `rex.window.occluded` from `WindowManager`/`onVisibilityChanged` heuristics.
4. **Echo latency validity.** "Next paint after input" over-counts when unrelated output is
   streaming and under-counts nothing. Accept, or restrict samples to inputs sent while no update
   arrived in the previous 100 ms (quiet-terminal filter)? Recommendation: record both, with a bool
   attribute `rex.input.quiet`.
5. **API 28 frame commit.** FrameMetrics exists on 28, so the correlation in 4.4 works; confirm
   `INTRINSIC_VSYNC_TIMESTAMP` behaviour on ARC, where vsync is virtualized.
6. **Multiple connections.** Sessions are app-wide; several servers can be connected. Latency
   metrics apply to the active one only. Is a per-connection ordinal (0..3) attribute wanted, or is
   `rex.route` enough? Recommendation: `rex.route` only.
7. **`device.model.identifier` on disk.** Kept LOCAL for telling the phone from the Chromebook when
   files are pooled by hand. Drop it if `rex.device.form` + `ram_class` proves sufficient.
8. **Benchmark builds.** Should the `benchmark` module read `metrics.jsonl` to assert latency
   budgets, making the catalog a test contract?

## 12. Round 12 implementation notes

What shipped in `rexling-android/app/src/main/java/dev/shulhi/rex/metrics/`, and where it differs from the proposal above:

- `rex.frame.interval` became **`rex.frame.wait`**: time from the app wanting a frame (output queued for display) to the vsync of
  the frame that served it. A plain vsync-to-vsync interval mixes idle gaps with throttling; the wait does not. `rex.frame.throttled`
  counts waits >= 900 ms whose frame took <= 50 ms.
- `rex.input.echo.latency` carries `rex.input.quiet` (open question 4): no update arrived in the 100 ms before the input.
- New counter `rex.input.pastes` (keys and pastes are counted separately).
- `rex.tailscale.startup` is not emitted yet (needs the Go side). Interim: `rex.app.launch` carries `tailscale_running` and the
  attribute `rex.tailscale.built_in`.
- `rex.disconnect.cause` is derived in Kotlin (user, app_paused, network_lost/changed within 3 s, tailscale/tls/auth/timeout from
  the error class, eof/reset from the message); a typed close code from core is still open question 1.
- LOCAL fields: `rex.stall.top_frame` and `rex.process.previous` (the dead process's id) live in an event's `l` map;
  `device.model.identifier` was left out of the resource (form factor + RAM class were enough so far).
- Extra startup section `alerts_init` ("RexModel + alerts").
- Recovered checkpoint lines and checkpoint-only records carry `seq: -1`.
- Logcat echo (tag `RexStats`) happens in debug builds only.
- Not done yet: generating the catalog tables from `Catalog`, the CI grep, an "Export metrics" share action, the Go and Rust
  additions.

Round 13 (after the first Chromebook data):

- Core now publishes `errorSource` and `errorKind`, fixed codes set where the connection is lost (`recover(source, error)` in
  `rexling-core/jni/src/engine.rs`; `retry`/`network` for app-requested reconnects). `rex.connection.close` carries them as
  `rex.disconnect.source` and `rex.failure.kind`, plus `rex.disconnect.to` (the phase it went to) and `m.lifetime_ms`.
  New cause `app_retry`: the app asked core to reconnect while connected. This answers open question 1 without a protocol change.
- `rex.frame.throttled` missed ChromeOS throttling: there the ~1 s wait happens inside the frame (UI thread blocked in
  `nSyncAndDrawFrame`), not before it, and the window still reports `top_focused`. New histogram `rex.frame.long.duration`
  (frames >= 250 ms) by `rex.frame.phase`, the FrameMetrics component that took most of the frame (`unattributed` = time outside
  every component). A frame >= 900 ms whose dominant phase is sync, swap, gpu, unknown_delay or unattributed now also counts as
  throttled.
- `rex.frame.wait` is sampled only when output was queued for display, so its count is far below `rex.frame.count` by design.
- `rex.output.latency` gained phase `present` (draw end to frame commit), so decode + queue + draw + present add up to total; on
  ChromeOS the throttle shows up there.

## Round 17: scroll metrics, send stage, keystroke slices

Adapted from mikeyobrien's unmerged shulhi/rexling#5 (Apache-2.0); results go to the catalog, not logcat.

- `rex.input.send.duration` {rex.input.kind}: key handler to the native layer accepting the input.
  `rex.input.echo.latency` now starts at the key handler, so it includes this stage.
- Scrollback gestures (`metrics/ScrollMetrics.kt`, `ScrollSink`), by `rex.scroll.kind` (drag, fling):
  `rex.scroll.touch.latency` (touch move to the frame that drew it), `rex.scroll.catchup.duration`
  (whole-line request to a drawn frame at that offset) and `rex.scroll.fling.interval` (frame
  intervals while a fling animates). Counters: `rex.scroll.gestures`, `rex.scroll.lines`,
  `rex.scroll.catchup.unresolved`, `rex.scroll.fling.janky` (>1.5 refresh intervals), `rex.scroll.clamped`.
  Application scroll (wheel events to vim or less) is not measured.
- Perfetto async slices `Rexling.keystroke` (key handler to the frame commit that shows the response,
  only while tracing) and `Rexling.scroll` (per gesture), API 29+.
