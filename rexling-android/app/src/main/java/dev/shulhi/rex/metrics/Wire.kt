package dev.shulhi.rex.metrics

/**
 * Every attribute value is an enum with a fixed wire string (docs/metrics-design.md, section 4.2).
 * There is no way to attach a free-form string, so hostnames, messages or terminal content cannot
 * reach the metrics file.
 */
interface Wire { val wire: String }

enum class Route(override val wire: String): Wire {
    PHONE("phone"), BUILTIN("builtin"), UNKNOWN("unknown");
    companion object { fun of(key: String?) = entries.firstOrNull {it.wire==key} ?: UNKNOWN }
}

enum class Screen(override val wire: String): Wire {
    TERMINAL("terminal"), SWITCHER("switcher"), ALL_PANES("all_panes"), SERVERS("servers"),
    SETTINGS("settings"), SHEET_OTHER("sheet_other"), LAUNCH("launch")
}

enum class WindowState(override val wire: String): Wire {
    TOP_FOCUSED("top_focused"), RESUMED_UNFOCUSED("resumed_unfocused"),
    VISIBLE_NOT_RESUMED("visible_not_resumed"), HIDDEN("hidden")
}

enum class ConnectType(override val wire: String): Wire { CONNECT("connect"), RECONNECT("reconnect") }

enum class ConnectOutcome(override val wire: String): Wire { OK("ok"), ERROR("error"), PENDING("pending"), CANCELLED("cancelled") }

enum class ConnectFrom(override val wire: String): Wire {
    IDLE("idle"), CONNECTING("connecting"), RECONNECTING("reconnecting"), PAUSED("paused"), ERROR("error"), OTHER("other");
    companion object {
        fun of(phase: String) = when(phase) {
            "","disconnected","stopped" -> IDLE
            "connecting" -> CONNECTING
            "reconnecting" -> RECONNECTING
            "paused" -> PAUSED
            "error","failed" -> ERROR
            else -> OTHER
        }
    }
}

/** Coarse failure class. [classify] runs before the metrics boundary; the message itself is never kept. */
enum class ErrorType(override val wire: String): Wire {
    NONE("none"), TIMEOUT("timeout"), REFUSED("refused"), DNS("dns"), UNREACHABLE("unreachable"),
    TAILSCALE("tailscale"), AUTH("auth"), TLS("tls"), DROPPED("dropped"), OTHER("other");
    companion object {
        fun classify(message: String): ErrorType {
            val m=message.lowercase()
            return when {
                m.isBlank() -> NONE
                "timeout" in m || "timed out" in m || "deadline" in m -> TIMEOUT
                "refused" in m -> REFUSED
                "no such host" in m || "resolve" in m || "dns" in m -> DNS
                "unreachable" in m || "no route" in m -> UNREACHABLE
                "tailscale" in m || "nostate" in m -> TAILSCALE
                "auth" in m || "permission" in m || "denied" in m || "key" in m -> AUTH
                "tls" in m || "certificate" in m || "x509" in m -> TLS
                "reset" in m || "broken pipe" in m || "eof" in m || "closed" in m -> DROPPED
                else -> OTHER
            }
        }
    }
}

enum class DisconnectCause(override val wire: String): Wire {
    USER("user"), APP_PAUSED("app_paused"), NETWORK_LOST("network_lost"), NETWORK_CHANGED("network_changed"),
    KEEPALIVE_TIMEOUT("keepalive_timeout"), PEER_RESET("peer_reset"), PEER_EOF("peer_eof"),
    SERVER_RESTART("server_restart"), TAILSCALE_DOWN("tailscale_down"), AUTH_REVOKED("auth_revoked"),
    TLS("tls"), PROTOCOL("protocol"), APP_RETRY("app_retry"), UNKNOWN("unknown")
}

/** Which core code path dropped the connection (core's errorSource). */
enum class DisconnectSource(override val wire: String): Wire {
    CONNECT("connect"), ATTACH("attach"), EVENT("event"), CONTROL_READ("control_read"), DATA_READ("data_read"),
    DATA_DECODE("data_decode"), HEARTBEAT("heartbeat"), INPUT("input"), INPUT_ACK("input_ack"), RELEASE("release"),
    COMMAND("command"), RETRY("retry"), NETWORK("network"), PAUSE("pause"), RESUME("resume"), NONE("none"), UNKNOWN("unknown");
    companion object { fun of(code: String) = if(code.isEmpty()) NONE else entries.firstOrNull {it.wire==code} ?: UNKNOWN }
}

/** The kind of failure behind a connection loss (core's errorKind). */
enum class FailureKind(override val wire: String): Wire {
    IO_TIMEOUT("io_timeout"), IO_RESET("io_reset"), IO_EOF("io_eof"), IO_REFUSED("io_refused"), IO_OTHER("io_other"),
    RPC("rpc"), RPC_NOT_FOUND("rpc_not_found"), TIMEOUT("timeout"), WEBSOCKET("websocket"), CLOSED("closed"),
    DECODE("decode"), OTHER("other"), NONE("none"), UNKNOWN("unknown");
    companion object { fun of(code: String) = if(code.isEmpty()) NONE else entries.firstOrNull {it.wire==code} ?: UNKNOWN }
}

/** The FrameMetrics component that took most of a long frame; UNATTRIBUTED is time outside every component. */
enum class FramePhase(override val wire: String): Wire {
    UNKNOWN_DELAY("unknown_delay"), INPUT("input"), ANIMATION("animation"), LAYOUT("layout"), DRAW("draw"),
    SYNC("sync"), COMMAND_ISSUE("command_issue"), SWAP("swap"), GPU("gpu"), UNATTRIBUTED("unattributed")
}

enum class LaunchType(override val wire: String): Wire { FIRST_AFTER_UPDATE("first_after_update"), COLD("cold") }

/** decode + queue + draw + present ≈ total; present is draw end to the frame finishing (sync, swap, compositor). */
enum class LatencyPhase(override val wire: String): Wire { DECODE("decode"), QUEUE("queue"), DRAW("draw"), PRESENT("present"), TOTAL("total") }

enum class InputKind(override val wire: String): Wire { KEY("key"), PASTE("paste") }

/** A local scrollback gesture: a drag, or a drag released fast enough to fling. */
enum class ScrollKind(override val wire: String): Wire { DRAG("drag"), FLING("fling") }

enum class ExitReason(override val wire: String): Wire {
    EXIT_SELF("exit_self"), SIGNALED("signaled"), LOW_MEMORY("low_memory"), CRASH("crash"), CRASH_NATIVE("crash_native"),
    ANR("anr"), INITIALIZATION_FAILURE("initialization_failure"), PERMISSION_CHANGE("permission_change"),
    EXCESSIVE_RESOURCE_USAGE("excessive_resource_usage"), USER_REQUESTED("user_requested"), USER_STOPPED("user_stopped"),
    DEPENDENCY_DIED("dependency_died"), FREEZER("freezer"), PACKAGE_STATE_CHANGE("package_state_change"),
    PACKAGE_UPDATED("package_updated"), OTHER("other"), UNKNOWN("unknown"), UNAVAILABLE("unavailable");
    companion object {
        /** ApplicationExitInfo.REASON_* constants (stable platform values). */
        fun of(reason: Int) = when(reason) {
            0 -> UNKNOWN; 1 -> EXIT_SELF; 2 -> SIGNALED; 3 -> LOW_MEMORY; 4 -> CRASH; 5 -> CRASH_NATIVE; 6 -> ANR
            7 -> INITIALIZATION_FAILURE; 8 -> PERMISSION_CHANGE; 9 -> EXCESSIVE_RESOURCE_USAGE; 10 -> USER_REQUESTED
            11 -> USER_STOPPED; 12 -> DEPENDENCY_DIED; 13 -> OTHER; 14 -> FREEZER; 15 -> PACKAGE_STATE_CHANGE; 16 -> PACKAGE_UPDATED
            else -> OTHER
        }
    }
}

enum class ExitImportance(override val wire: String): Wire {
    FOREGROUND("foreground"), VISIBLE("visible"), SERVICE("service"), CACHED("cached"), OTHER("other");
    companion object {
        /** RunningAppProcessInfo.IMPORTANCE_* values. */
        fun of(importance: Int) = when {
            importance<=100 -> FOREGROUND
            importance<=200 -> VISIBLE
            importance<=300 -> SERVICE
            importance>=400 -> CACHED
            else -> OTHER
        }
    }
}

enum class SessionEnd(override val wire: String): Wire { BACKGROUND("background"), PROCESS_DEATH("process_death"), FINISH("finish") }

/** Startup sections named in code (StartupTrace.section/mark); anything else is dropped from the launch record. */
enum class StartupSection(override val wire: String, val traceName: String): Wire {
    LOAD_LIBRARY("load_library","loadLibrary rex_android"),
    NATIVE_CREATE("native_create","NativeBridge.create"),
    FONTS_PRELOAD("fonts_preload","preload terminal fonts"),
    TILES_PRELOAD("tiles_preload","preload program tiles"),
    PORT_FORWARDS_INIT("port_forwards_init","PortForwards.initialize"),
    NETWORK_INIT("network_init","NetworkSettings.initialize"),
    NETWORK_MIGRATE_KEYS("network_migrate_keys","network: migrateKeys"),
    NETWORK_INTERFACES("network_interfaces","network: interfaces"),
    NETWORK_CONFIGURE("network_configure","network: configure"),
    LAUNCH_REVEAL("launch_reveal","launch reveal"),
    MODEL_INIT("model_init","RexModel.init"),
    ALERTS_INIT("alerts_init","RexModel + alerts"),
    TERMINAL_FONTS("terminal_fonts","terminal fonts");
    companion object { private val byTrace=entries.associateBy {it.traceName}; fun of(traceName: String)=byTrace[traceName] }
}
