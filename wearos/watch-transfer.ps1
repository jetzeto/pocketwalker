# Requires PowerShell 7 and Android SDK Platform Tools. Firmware/saves stay local.
param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [string]$AdbPath = 'adb',
    [string]$ApkPath = "$PSScriptRoot/PocketWalker-Watch7-prototype.apk",
    [string]$FirmwarePath,
    [string]$SavePath,
    [string]$ExportSavePath,
    [switch]$SkipInstall
)
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) { throw 'Run this script in PowerShell 7 (pwsh).' }
$appId = 'org.jetzeto.pocketwalkerwear'
$adbCommand = (Get-Command $AdbPath -ErrorAction Stop).Source
function Invoke-WatchAdb([string[]]$AdbArguments) {
    & $adbCommand -s $Serial @AdbArguments
    if ($LASTEXITCODE -ne 0) { throw "ADB failed: $($AdbArguments -join ' ')" }
}
function Copy-WatchStream([string[]]$AdbArguments, [string]$InputFile, [string]$OutputFile) {
    $info = [Diagnostics.ProcessStartInfo]::new($adbCommand)
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.CreateNoWindow = $true
    foreach ($argument in @('-s', $Serial) + $AdbArguments) { $info.ArgumentList.Add($argument) }
    $process = [Diagnostics.Process]::new(); $process.StartInfo = $info
    $null = $process.Start()
    $errorTask = $process.StandardError.ReadToEndAsync()
    $destination = if ($OutputFile) { [IO.File]::Create($OutputFile) } else { [IO.Stream]::Null }
    try {
        $readTask = $process.StandardOutput.BaseStream.CopyToAsync($destination)
        if ($InputFile) {
            $source = [IO.File]::OpenRead((Resolve-Path -LiteralPath $InputFile))
            try { $source.CopyTo($process.StandardInput.BaseStream) } finally { $source.Dispose() }
        }
        $process.StandardInput.Close()
        $process.WaitForExit(); $readTask.GetAwaiter().GetResult()
        if ($process.ExitCode -ne 0) { throw $errorTask.GetAwaiter().GetResult() }
    } finally { if ($OutputFile) { $destination.Dispose() }; $process.Dispose() }
}
if ($FirmwarePath -and (Get-Item -LiteralPath $FirmwarePath).Length -ne 49152) { throw 'Firmware must be exactly 48 KiB.' }
if ($SavePath) {
    $saveFile = Get-Item -LiteralPath $SavePath
    if ($saveFile.Length -gt 64MB) { throw 'Save exceeds 64 MiB.' }
    $stream = $saveFile.OpenRead()
    try { $header = [byte[]]::new(8); $null = $stream.Read($header,0,8) } finally { $stream.Dispose() }
    if ($saveFile.Length -ne 65536 -and [Text.Encoding]::ASCII.GetString($header) -ne 'PWSAV001') { throw 'Choose a .pwsav or 64 KiB EEPROM file.' }
}
if ($ExportSavePath -and (Test-Path -LiteralPath $ExportSavePath)) { throw 'Export destination exists; choose a new filename.' }
if (!$SkipInstall) { Invoke-WatchAdb @('install','-r',(Resolve-Path -LiteralPath $ApkPath).Path) }
# This stops the app before accessing its private save. If it is running, pause
# and save from the app menu first so the most recent progress is on disk.
Invoke-WatchAdb @('shell','am','force-stop',$appId)
Invoke-WatchAdb @('shell','-T','run-as',$appId,'mkdir','-p','files')
if ($ExportSavePath) {
    Copy-WatchStream @('exec-out','run-as',$appId,'cat','files/walker.pwsav') '' $ExportSavePath
    Write-Output "Exported save to $ExportSavePath"
}
foreach ($item in @(@($FirmwarePath,'firmware.bin'),@($SavePath,'walker.pwsav'))) {
    if (!$item[0]) { continue }
    $temp = "files/import-$($item[1]).tmp"
    Copy-WatchStream @('shell','-T','run-as',$appId,'tee',$temp) $item[0] ''
    $length = & $adbCommand -s $Serial shell -T run-as $appId wc -c $temp
    if ($LASTEXITCODE -ne 0 -or [long](($length.Trim() -split '\s+')[0]) -ne (Get-Item -LiteralPath $item[0]).Length) { throw 'Transferred file length mismatch; existing file retained.' }
    $existing = & $adbCommand -s $Serial shell -T run-as $appId ls files
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect app private files.' }
    if ($existing -contains $item[1]) { Invoke-WatchAdb @('shell','-T','run-as',$appId,'cp',"files/$($item[1])","files/$($item[1]).previous") }
    Invoke-WatchAdb @('shell','-T','run-as',$appId,'mv',$temp,"files/$($item[1])")
}
Invoke-WatchAdb @('shell','am','start','-n',"$appId/.MainActivity")
Write-Output 'Open Menu > Start walker on the watch. Set the melonDS phone IP and port 8081 under Connect to melonDS.'
