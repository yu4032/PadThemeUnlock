package com.hellovoid.padthemeunlock.config

import android.util.Log
import java.util.concurrent.TimeUnit

/**
 * Formats and atomically publishes the HyperOS 4 Launcher Big Icon config file
 * consumed by `libpadthemeunlock_bigicon.so` inside `com.miui.home`.
 */
object BigIconConfigPublisher {
    private const val TAG = "PadThemeUnlock-BigIcon"
    const val CONF_FILE_NAME = "padthemeunlock-bigicon.conf"

    private const val MEMLOCK_TARGET_BYTES = 4 * 1024 * 1024

    // Never lower an existing limit: LiquidDock can share this process.
    // A verified hyos_spawner passes the raised limit to future launchers.
    private val raiseMemlockScript = """
        raise_memlock() {
            PID="${'$'}1"
            ROLE="${'$'}2"
            LIM="${'$'}(awk '${'$'}1=="Max" && ${'$'}2=="locked" && ${'$'}3=="memory" {print ${'$'}4, ${'$'}5}' "/proc/${'$'}PID/limits" 2>/dev/null || true)"
            set -- ${'$'}LIM
            [ "${'$'}#" -eq 2 ] || { echo "MEMLOCK_UNAVAILABLE pid=${'$'}PID"; return 0; }
            SOFT="${'$'}1"
            HARD="${'$'}2"
            case "${'$'}HARD" in
                unlimited) ;;
                ""|*[!0-9]*) echo "MEMLOCK_UNAVAILABLE pid=${'$'}PID"; return 0 ;;
                *) if [ "${'$'}HARD" -lt $MEMLOCK_TARGET_BYTES ]; then
                       toybox ulimit -P "${'$'}PID" -Hl $MEMLOCK_TARGET_BYTES || echo "MEMLOCK_RAISE_FAILED pid=${'$'}PID hard"
                   fi ;;
            esac
            case "${'$'}SOFT" in
                unlimited) ;;
                ""|*[!0-9]*) echo "MEMLOCK_UNAVAILABLE pid=${'$'}PID"; return 0 ;;
                *) if [ "${'$'}SOFT" -lt $MEMLOCK_TARGET_BYTES ]; then
                       toybox ulimit -P "${'$'}PID" -Sl $MEMLOCK_TARGET_BYTES || echo "MEMLOCK_RAISE_FAILED pid=${'$'}PID soft"
                   fi ;;
            esac
            awk -v pid="${'$'}PID" -v role="${'$'}ROLE" -v target="$MEMLOCK_TARGET_BYTES" '
                ${'$'}1=="Max" && ${'$'}2=="locked" && ${'$'}3=="memory" {
                    ready=(${'$'}4=="unlimited" || ${'$'}4+0>=target) && (${'$'}5=="unlimited" || ${'$'}5+0>=target)
                    print "MEMLOCK pid=" pid " role=" role " soft=" ${'$'}4 " hard=" ${'$'}5 " ready=" ready
                }' "/proc/${'$'}PID/limits" 2>/dev/null || true
        }
        # Resolve the actual parent as well as a named spawner: some builds
        # expose a different process name even when the executable matches.
        PARENT=
        case "${'$'}P" in
            ""|*[!0-9]*) ;;
            *) PARENT="${'$'}(awk '${'$'}1=="PPid:" {print ${'$'}2}' "/proc/${'$'}P/status" 2>/dev/null || true)" ;;
        esac
        for PP in ${'$'}PARENT ${'$'}(pidof hyos_spawner || true); do
            case "${'$'}PP" in ""|*[!0-9]*) continue ;; esac
            if [ "${'$'}(readlink "/proc/${'$'}PP/exe" 2>/dev/null || true)" = "/system_ext/bin/hyos_spawner" ]; then
                raise_memlock "${'$'}PP" spawner
            fi
        done
        case "${'$'}P" in
            ""|*[!0-9]*) ;;
            *) if [ "${'$'}(tr '\000' '\n' < "/proc/${'$'}P/cmdline" 2>/dev/null | head -n 1)" = "${ModuleConfig.LAUNCHER_PACKAGE}" ]; then
                   raise_memlock "${'$'}P" launcher
               else
                   echo "MEMLOCK_UNAVAILABLE launcher_pid=${'$'}P"
               fi ;;
        esac
    """.trimIndent()

    data class PublishResult(val ok: Boolean, val detail: String = "", val memlockReady: Boolean = false)
    data class RestartResult(val restarted: Boolean, val memlockReady: Boolean)

    internal fun isLauncherMemlockReady(output: String): Boolean =
        output.lineSequence().any { it.startsWith("MEMLOCK pid=") && it.contains(" role=launcher ") && it.endsWith(" ready=1") }

    private fun runRoot(command: String, timeoutSeconds: Long = 15): Pair<Int, String> {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        process.outputStream.close()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return -1 to "Root command timed out"
        }
        val output = process.inputStream.bufferedReader().readText().trim()
        return process.exitValue() to output
    }

    /** Used when the module opens or at boot after the user previously enabled BigIcon. */
    fun ensureLauncherMemlock(): Boolean = runCatching {
        val (exit, output) = runRoot("""
            set -eu
            P="${'$'}(pidof -s ${ModuleConfig.LAUNCHER_PACKAGE} || true)"
            $raiseMemlockScript
        """.trimIndent(), timeoutSeconds = 7)
        Log.i(TAG, "memlock refresh: exit=$exit $output")
        exit == 0 && isLauncherMemlockReady(output)
    }.getOrElse { error ->
        Log.w(TAG, "Launcher memlock refresh failed", error)
        false
    }

    fun formatConf(enabled: Boolean, alignIcon: Boolean, titleEnabled: Boolean): String {
        if (!enabled) return "enabled=0\n"
        val align = if (alignIcon) 1 else 0
        // Fill mode hides titles by policy.
        val title = if (alignIcon && titleEnabled) 1 else 0
        return "enabled=1\nalign_icon=$align\ntitle_enabled=$title\n"
    }

    fun publish(enabled: Boolean, alignIcon: Boolean, titleEnabled: Boolean): PublishResult {
        val conf = formatConf(enabled, alignIcon, titleEnabled)
        val innerScript = """
            CE=/data/user/0/${ModuleConfig.LAUNCHER_PACKAGE}/files
            DE=/data/user_de/0/${ModuleConfig.LAUNCHER_PACKAGE}/files
            [ -d "${'$'}CE" ] && [ -d "${'$'}DE" ] || exit 21
            umask 077
            TDE="${'$'}(mktemp "${'$'}DE/.$CONF_FILE_NAME.XXXXXX")"
            TCE="${'$'}(mktemp "${'$'}CE/.$CONF_FILE_NAME.XXXXXX")"
            trap "rm -f ${'$'}TDE ${'$'}TCE" EXIT
            cat > "${'$'}TDE"
            cp "${'$'}TDE" "${'$'}TCE"
            U="${'$'}(stat -c %u "${'$'}CE")"
            chown "${'$'}U:${'$'}U" "${'$'}TDE" "${'$'}TCE"
            chmod 600 "${'$'}TDE" "${'$'}TCE"
            mv -f "${'$'}TDE" "${'$'}DE/$CONF_FILE_NAME"
            mv -f "${'$'}TCE" "${'$'}CE/$CONF_FILE_NAME"
            echo RESULT_OK
        """.trimIndent()
        val command = """
            set -eu
            P="${'$'}(pidof -s ${ModuleConfig.LAUNCHER_PACKAGE} || true)"
            ${if (enabled) raiseMemlockScript else ""}
            case "${'$'}P" in
                ""|*[!0-9]*)
                    sh -eu -c '$innerScript'
                    ;;
                *)
                    nsenter -t "${'$'}P" -m -- sh -eu -c '$innerScript'
                    ;;
            esac
        """.trimIndent()
        return runCatching {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            process.outputStream.use { it.write(conf.toByteArray(Charsets.UTF_8)) }
            val output = process.inputStream.bufferedReader().readText().trim()
            val exit = process.waitFor()
            val ok = exit == 0 && output.lineSequence().any { it.trim() == "RESULT_OK" }
            if (!ok) {
                Log.w(TAG, "BigIcon conf publish failed: exit=$exit $output")
            } else if (enabled) {
                Log.i(TAG, output.lineSequence().filter { it.startsWith("MEMLOCK") }.joinToString("; "))
            }
            PublishResult(ok = ok, detail = output, memlockReady = !enabled || isLauncherMemlockReady(output))
        }.getOrElse { error ->
            Log.w(TAG, "BigIcon conf publish failed", error)
            PublishResult(ok = false, detail = error.message.orEmpty())
        }
    }

    fun restartLauncher(enabled: Boolean): RestartResult {
        return runCatching {
            // A new launcher may receive a fresh 64 KiB hard cap even if the
            // previous process and its spawner were raised. Start HOME only
            // for the explicit restart button, then check the new PID.
            val command = """
                set -eu
                am force-stop ${ModuleConfig.LAUNCHER_PACKAGE}
                echo RESTART_OK
                ${if (enabled) """
                    am start -a android.intent.action.MAIN -c android.intent.category.HOME -p ${ModuleConfig.LAUNCHER_PACKAGE} >/dev/null 2>&1 || true
                    P=""
                    for i in 1 2 3 4 5 6 7 8 9 10; do
                        P="${'$'}(pidof -s ${ModuleConfig.LAUNCHER_PACKAGE} || true)"
                        case "${'$'}P" in ""|*[!0-9]*) sleep 0.5 ;; *) break ;; esac
                    done
                    $raiseMemlockScript
                """.trimIndent() else ""}
            """.trimIndent()
            val (exit, output) = runRoot(command)
            Log.i(TAG, "Launcher restart: exit=$exit $output")
            RestartResult(
                restarted = exit == 0 && output.lineSequence().any { it == "RESTART_OK" },
                memlockReady = !enabled || isLauncherMemlockReady(output),
            )
        }.getOrElse { error ->
            Log.w(TAG, "Launcher restart failed", error)
            RestartResult(restarted = false, memlockReady = false)
        }
    }
}
