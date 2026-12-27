package com.hellovoid.padthemeunlock.config

import android.util.Log

/**
 * Formats and atomically publishes the HyperOS 4 Launcher Big Icon config file
 * consumed by `libpadthemeunlock_bigicon.so` inside `com.miui.home`.
 */
object BigIconConfigPublisher {
    private const val TAG = "PadThemeUnlock-BigIcon"
    const val CONF_FILE_NAME = "padthemeunlock-bigicon.conf"

    data class PublishResult(val ok: Boolean, val detail: String = "")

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
            }
            PublishResult(ok = ok, detail = output)
        }.getOrElse { error ->
            Log.w(TAG, "BigIcon conf publish failed", error)
            PublishResult(ok = false, detail = error.message.orEmpty())
        }
    }

    fun restartLauncher(): Boolean {
        return runCatching {
            val process = ProcessBuilder("su", "-c", "am force-stop ${ModuleConfig.LAUNCHER_PACKAGE}")
                .redirectErrorStream(true)
                .start()
            val exit = process.waitFor()
            exit == 0
        }.getOrElse { error ->
            Log.w(TAG, "Launcher restart failed", error)
            false
        }
    }
}
