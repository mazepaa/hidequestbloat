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
    private static final int MAX_LINES = 350;
    private static final int MAX_LINE_CHARS = 300;
    private static final long TIMEOUT_MS = 20_000;

    private static final String SCRIPT =
            "LOGDIR=/data/adb/lspd/log\n"
            + "echo '=== VRSHELL MODULE LOG ==='\n"
            + "found=0\n"
            + "for f in /data/user/0/com.oculus.vrshell/files/hidequestbloat-pathway.log "
            + "/data/user/0/com.oculus.vrshell/files/hidequestbloat-pathway.log.1; do\n"
            + "  if [ -r \"$f\" ]; then found=1; echo \"### $f\"; tail -n 120 \"$f\"; fi\n"
            + "done\n"
            + "if [ \"$found\" = 0 ]; then echo 'missing: hidequestbloat-pathway.log is not readable from this shell "
            + "or was not created'; fi\n"
            + "echo '=== NUXD MODULE LOG ==='\n"
            + "if [ -r /data/user/0/com.meta.environment.prod.nuxd/files/hidequestbloat-pathway.log ]; then "
            + "tail -n 120 /data/user/0/com.meta.environment.prod.nuxd/files/hidequestbloat-pathway.log; "
            + "else echo 'missing: NUXD log not created/readable'; fi\n"
            + "echo '=== VRSHELL / NUXD PROCESS DEATH EVENTS ==='\n"
            + "logcat -b events -d -v threadtime 2>&1 | grep -E 'am_proc_died|am_crash|am_kill' | grep -E 'vrshell|nuxd|systemux' | tail -n 40\n"
            + "echo '=== CRASH BUFFER ==='\n"
            + "logcat -b crash -d -v threadtime 2>&1 | tail -n 60\n"
            + "echo '=== ROOT ==='\n"
            + "id\n"
            + "echo '=== LSPOSED LOG FILES ==='\n"
            + "if [ -d \"$LOGDIR\" ]; then ls -l \"$LOGDIR\" 2>&1 | head -n 12; "
            + "else echo \"missing: $LOGDIR\"; fi\n"
            + "files=$(ls -t \"$LOGDIR\"/modules* 2>/dev/null | head -n 2)\n"
            + "if [ -z \"$files\" ]; then echo 'missing: no modules log in LSPosed log directory'; fi\n"
            + "for f in $files; do\n"
            + "  echo \"=== MODULE LOG: $f (matches: $(grep -c HideQuestBloat \"$f\")) ===\"\n"
            + "  grep HideQuestBloat \"$f\" | tail -n 60\n"
            + "done\n"
            + "echo '=== LOGCAT: HideQuestBloat ==='\n"
            + "logcat -b all -d -v threadtime 2>&1 | grep HideQuestBloat | tail -n 40\n"
            + "echo '=== LOGCAT: LSPosed + VrShell ==='\n"
            + "logcat -b all -d -v threadtime 2>&1 | grep -E 'LSPosed.*(vrshell|hidequestbloat|nuxd)' "
            + "| tail -n 40\n"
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