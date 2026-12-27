package com.easytier.mc.common.process;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Windows helper that runs the EasyTier core with administrator rights through
 * the standard UAC prompt, without elevating Minecraft itself.
 *
 * <p>EasyTier's Wintun adapter and its Windows Firewall allowlist entries can
 * only be created by an elevated process. When the game itself is not elevated
 * and the player wants TUN mode, a small PowerShell supervisor is started:
 * <ul>
 *   <li>a non-elevated outer part shows one UAC prompt and waits for the helper;</li>
 *   <li>the elevated helper starts the core, streams its stdout/stderr into the
 *       usual {@code easytier-core.log}, and acts as a watchdog;</li>
 *   <li>the core is terminated when Minecraft exits (parent PID disappears) or
 *       when {@link EasyTierProcessManager#stop()} writes the stop signal file,
 *       so no elevated process is ever left behind.</li>
 * </ul>
 *
 * Only PowerShell built into Windows is used; nothing has to be downloaded.
 */
public final class WindowsElevation {

    private static final String SCRIPT_NAME = "easytier-elevate.ps1";
    private static final long DETECT_TIMEOUT_SECONDS = 5L;

    private static volatile Boolean elevatedCache;

    private WindowsElevation() {
    }

    /**
     * Whether this JVM already runs with an elevated (high integrity) token.
     * Checked once through {@code whoami /groups}; any failure is treated as
     * "not elevated" so the normal launch path is still attempted.
     */
    public static boolean isProcessElevated() {
        Boolean cached = elevatedCache;
        if (cached != null) {
            return cached;
        }
        boolean elevated = false;
        Process p = null;
        try {
            p = new ProcessBuilder("whoami", "/groups").redirectErrorStream(true).start();
            byte[] output = readAll(p);
            if (p.waitFor(DETECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                String text = new String(output, StandardCharsets.US_ASCII);
                // High Mandatory Level or System Mandatory Level.
                elevated = text.contains("S-1-16-12288") || text.contains("S-1-16-16384");
            } else {
                p.destroyForcibly();
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
        elevatedCache = elevated;
        return elevated;
    }

    /** Only used by {@link #isProcessElevated()}; whoami output is a few kilobytes at most. */
    private static byte[] readAll(Process p) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = p.getInputStream().read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /**
     * Starts the UAC-supervised core. The returned process is the non-elevated
     * outer helper, which exits when the elevated helper (and therefore the
     * core) exits, so {@link Process#isAlive()} keeps its usual meaning.
     */
    public static Process start(Path binary, Path configFile, Path logFile, String rpcPortal,
                                Path stopFile) throws IOException {
        Path script = logFile.toAbsolutePath().resolveSibling(SCRIPT_NAME);
        Files.write(script, SCRIPT.getBytes(StandardCharsets.US_ASCII));
        String powershell = System.getenv("SystemRoot") == null
                ? "powershell.exe"
                : System.getenv("SystemRoot") + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
        List<String> command = new ArrayList<>();
        command.add(Files.exists(java.nio.file.Paths.get(powershell)) ? powershell : "powershell.exe");
        command.add("-WindowStyle");
        command.add("Hidden");
        command.add("-NoProfile");
        command.add("-NonInteractive");
        command.add("-ExecutionPolicy");
        command.add("Bypass");
        command.add("-File");
        command.add(script.toString());
        command.add("-Elevated");
        command.add("0");
        command.add("-Binary");
        command.add(binary.toAbsolutePath().toString());
        command.add("-ConfigFile");
        command.add(configFile.toAbsolutePath().toString());
        command.add("-LogFile");
        command.add(logFile.toAbsolutePath().toString());
        command.add("-RpcPortal");
        command.add(rpcPortal);
        command.add("-StopFile");
        command.add(stopFile.toAbsolutePath().toString());
        command.add("-ParentPid");
        command.add(String.valueOf(ProcessHandle.current().pid()));
        command.add("-Smoltcp");
        command.add("0");
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
        pb.redirectErrorStream(true);
        return pb.start();
    }

    /**
     * PowerShell supervisor. Kept ASCII-only so it is independent of the system
     * code page; the user-facing localisation lives in the Minecraft UI instead.
     */
    private static final String SCRIPT = String.join("\n",
            "param(",
            "  [string]$Binary = '',",
            "  [string]$ConfigFile = '',",
            "  [string]$LogFile = '',",
            "  [string]$RpcPortal = '',",
            "  [string]$StopFile = '',",
            "  [int]$ParentPid = 0,",
            "  [int]$Smoltcp = 0,",
            "  [int]$Elevated = 0",
            ")",
            "$ErrorActionPreference = 'Stop'",
            "if ($Elevated -ne 1) {",
            "  $hostExe = Join-Path $PSHOME 'powershell.exe'",
            "  $relaunch = @(",
            "    '-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-WindowStyle','Hidden',",
            "    '-File', ('\"' + $PSCommandPath + '\"'),",
            "    '-Elevated','1',",
            "    '-Binary', ('\"' + $Binary + '\"'),",
            "    '-ConfigFile', ('\"' + $ConfigFile + '\"'),",
            "    '-LogFile', ('\"' + $LogFile + '\"'),",
            "    '-RpcPortal', $RpcPortal,",
            "    '-StopFile', ('\"' + $StopFile + '\"'),",
            "    '-ParentPid', [string]$ParentPid,",
            "    '-Smoltcp', [string]$Smoltcp",
            "  )",
            "  try {",
            "    $helper = Start-Process -FilePath $hostExe -Verb RunAs -ArgumentList $relaunch -WindowStyle Hidden -PassThru",
            "  } catch {",
            "    [Console]::Error.WriteLine('[EasyTierMC] Administrator permission was declined or could not be obtained: ' + $_.Exception.Message)",
            "    exit 1223",
            "  }",
            "  if ($null -eq $helper) {",
            "    [Console]::Error.WriteLine('[EasyTierMC] Administrator permission was declined or could not be obtained.')",
            "    exit 1223",
            "  }",
            "  # Wait until the elevated helper is really gone. Polling by PID avoids",
            "  # relying on ExitCode, which can be unavailable across the UAC boundary.",
            "  while ($true) {",
            "    Start-Sleep -Milliseconds 300",
            "    $stillRunning = Get-Process -Id $helper.Id -ErrorAction SilentlyContinue",
            "    if ($null -eq $stillRunning) { break }",
            "  }",
            "  exit 0",
            "}",
            "$ErrorActionPreference = 'Continue'",
            "function Copy-CoreLog([string]$Path, [ref]$Position) {",
            "  if (-not (Test-Path -LiteralPath $Path)) { return }",
            "  $source = $null",
            "  try {",
            "    $source = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)",
            "    if ($source.Length -le $Position.Value) { return }",
            "    [void]$source.Seek($Position.Value, [System.IO.SeekOrigin]::Begin)",
            "    $count = [int]($source.Length - $Position.Value)",
            "    $buffer = New-Object byte[] $count",
            "    $read = $source.Read($buffer, 0, $count)",
            "    if ($read -le 0) { return }",
            "    $Position.Value += $read",
            "    $target = [System.IO.File]::Open($LogFile, [System.IO.FileMode]::Append, [System.IO.FileAccess]::Write, [System.IO.FileShare]::ReadWrite)",
            "    try { $target.Write($buffer, 0, $read); $target.Flush() } finally { $target.Close() }",
            "  } catch {",
            "  } finally {",
            "    if ($null -ne $source) { $source.Close() }",
            "  }",
            "}",
            "$outTmp = $LogFile + '.out.tmp'",
            "$errTmp = $LogFile + '.err.tmp'",
            "Remove-Item -LiteralPath $outTmp, $errTmp -Force -ErrorAction SilentlyContinue",
            "$coreArgs = @('--config-file', ('\"' + $ConfigFile + '\"'), '--rpc-portal', $RpcPortal)",
            "if ($Smoltcp -eq 1) { $coreArgs += @('--use-smoltcp', 'true') }",
            "try {",
            "  $core = Start-Process -FilePath $Binary -ArgumentList $coreArgs -RedirectStandardOutput $outTmp -RedirectStandardError $errTmp -WindowStyle Hidden -PassThru",
            "} catch {",
            "  [System.IO.File]::AppendAllText($LogFile, \"`r`n[EasyTierMC] Could not start the EasyTier core with administrator rights: \" + $_.Exception.Message + \"`r`n\")",
            "  exit 1",
            "}",
            "[long]$outPos = 0",
            "[long]$errPos = 0",
            "while (-not $core.HasExited) {",
            "  Start-Sleep -Milliseconds 200",
            "  Copy-CoreLog $outTmp ([ref]$outPos)",
            "  Copy-CoreLog $errTmp ([ref]$errPos)",
            "  if (Test-Path -LiteralPath $StopFile) { break }",
            "  if ($ParentPid -gt 0) {",
            "    if ($null -eq (Get-Process -Id $ParentPid -ErrorAction SilentlyContinue)) { break }",
            "  }",
            "}",
            "Start-Sleep -Milliseconds 150",
            "Copy-CoreLog $outTmp ([ref]$outPos)",
            "Copy-CoreLog $errTmp ([ref]$errPos)",
            "if (-not $core.HasExited) {",
            "  & taskkill.exe /PID $core.Id /T /F *> $null",
            "  try { [void]$core.WaitForExit(3000) } catch { }",
            "}",
            "Start-Sleep -Milliseconds 150",
            "Copy-CoreLog $outTmp ([ref]$outPos)",
            "Copy-CoreLog $errTmp ([ref]$errPos)",
            "Remove-Item -LiteralPath $outTmp, $errTmp -Force -ErrorAction SilentlyContinue",
            "Remove-Item -LiteralPath $StopFile -Force -ErrorAction SilentlyContinue",
            "exit 0",
            "");
}
