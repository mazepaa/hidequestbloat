package dev.hidequestbloat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Collects a short, bounded diagnostic report through one root shell session.
 *
 * <p>Only module-related lines are read: the newest LSPosed module logs filtered by the module
 * tag, plus the matching logcat lines. kmsg and the general system log are never dumped. Every
 * missing source is reported explicitly. The script is fed through stdin, so it needs no
 * command-line quoting.
 */
final class DiagnosticsCollector {
    private static final int MAX_LINES = 90;
    private static final int MAX_LINE_CHARS = 420;
    private static final long TIMEOUT_MS = 15_000;

    // Keep the report focused: recent module decisions, relevant process deaths,
    // and only the useful crash header/backtrace frames. Avoid full crash dumps.
    private static final String SCRIPT =
            "LOGDIR=/data/adb/lspd/log\n"
            + "echo '=== HQB PATHWAY ==='\n"
            + "for f in /data/user/0/com.oculus.vrshell/files/hidequestbloat-pathway.log /data/user/0/com.meta.environment.prod.nuxd/files/hidequestbloat-pathway.log; do\n"
            + "  if [ -r \"$f\" ]; then echo \"-- $(basename \"$f\") --\"; tail -n 16 \"$f\"; else echo \"-- missing: $(basename \"$f\") --\"; fi\n"
            + "done\n"
            + "echo '=== PROCESS DEATHS ==='\n"
            + "logcat -b events -d -v brief 2>/dev/null | grep -E 'am_proc_died|am_crash|am_kill' | grep -Ei 'vrshell|nuxd|systemux' | tail -n 8\n"
            + "echo '=== CRASH SUMMARY ==='\n"
            + "logcat -b crash -d -v brief 2>/dev/null | grep -E 'FATAL EXCEPTION|Fatal signal|Abort message|backtrace:|#[0-4][0-9] |am_crash|HideQuestBloat|Process:' | tail -n 18\n"
            + "echo '=== LSPOSED ==='\n"
            + "files=$(ls -t \"$LOGDIR\"/modules* 2>/dev/null | head -n 1)\n"
            + "if [ -n \"$files\" ]; then grep -Ei 'HideQuestBloat|SYSTEMUX|VRSHELL|com\\.oculus\\.systemux|com\\.oculus\\.vrshell' \"$files\" | tail -n 28; else echo 'no LSPosed module log'; fi\n"
            + "echo '=== LOGCAT HQB ==='\n"
            + "logcat -b all -d -v brief 2>/dev/null | grep -Ei 'HideQuestBloat|HideQuestBloat/Pathway|SYSTEMUX_LOAD_PACKAGE|VRSHELL_|com\\.oculus\\.systemux|com\\.oculus\\.vrshell' | tail -n 36\n"
            + "exit\n";

    private DiagnosticsCollector() {}

    /** Blocking; call from a background thread. Never returns null. */
    static String collect() {
        Process process = null;
        try {
            process = new ProcessBuilder("su").redirectErrorStream(true).start();
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(SCRIPT.getBytes(StandardCharsets.UTF_8));
            }
            final Process shell = process;
            final List<String> lines = Collections.synchronizedList(new ArrayList<String>());
            Thread reader = new Thread(new Runnable() {
                @Override public void run() {
                    try (BufferedReader in = new BufferedReader(new InputStreamReader(
                            shell.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = in.readLine()) != null && lines.size() < MAX_LINES) {
                            lines.add(line.length() > MAX_LINE_CHARS
                                    ? line.substring(0, MAX_LINE_CHARS) : line);
                        }
                    } catch (IOException ignored) {
                        // The stream closes when the shell is destroyed below.
                    }
                }
            }, "hqb-diag-read");
            reader.start();
            reader.join(TIMEOUT_MS);
            boolean timedOut = reader.isAlive();
            process.destroy();

            StringBuilder out = new StringBuilder();
            synchronized (lines) {
                for (String line : lines) out.append(line).append('\n');
            }
            if (timedOut) out.append("=== timed out after ").append(TIMEOUT_MS / 1000).append(" s ===\n");
            if (lines.size() >= MAX_LINES) out.append("=== truncated at ").append(MAX_LINES).append(" lines ===\n");
            return out.toString();
        } catch (Throwable t) {
            if (process != null) process.destroy();
            return "Could not read diagnostics: " + t;
        }
    }
}