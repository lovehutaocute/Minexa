#requires -Version 5.1
<#
  Gradle Debug Builder - GUI
  Place this file in the Android project root and run it.
  It executes: .\gradlew.bat assembleDebug
#>

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$ProjectDir = $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($ProjectDir)) { $ProjectDir = (Get-Location).Path }
$Wrapper = Join-Path $ProjectDir 'gradlew.bat'
$OutputApkDir = Join-Path $ProjectDir 'app\build\outputs\apk\debug'

$form = New-Object Windows.Forms.Form
$form.Text = 'Gradle Debug Builder'
$form.Size = New-Object Drawing.Size(820, 620)
$form.MinimumSize = New-Object Drawing.Size(720, 520)
$form.StartPosition = 'CenterScreen'
$form.BackColor = [Drawing.Color]::FromArgb(28, 30, 36)

$form.Font = New-Object Drawing.Font('Segoe UI', 9)
$form.ForeColor = [Drawing.Color]::FromArgb(235, 238, 245)

$header = New-Object Windows.Forms.Panel
$header.Dock = 'Top'; $header.Height = 112
$header.BackColor = [Drawing.Color]::FromArgb(38, 41, 50)
$form.Controls.Add($header)

$title = New-Object Windows.Forms.Label
$title.Text = 'ANDROID  /  DEBUG BUILD'
$title.Font = New-Object Drawing.Font('Segoe UI Semibold', 17)
$title.ForeColor = [Drawing.Color]::White
$title.Location = New-Object Drawing.Point(24, 18)
$title.AutoSize = $true
$header.Controls.Add($title)

$subtitle = New-Object Windows.Forms.Label
$subtitle.Text = '执行 Gradle assembleDebug · 实时输出构建日志'
$subtitle.ForeColor = [Drawing.Color]::FromArgb(170, 180, 195)
$subtitle.Location = New-Object Drawing.Point(27, 58)
$subtitle.AutoSize = $true
$header.Controls.Add($subtitle)

$projectLabel = New-Object Windows.Forms.Label
$projectLabel.Text = "项目目录：$ProjectDir"
$projectLabel.ForeColor = [Drawing.Color]::FromArgb(190, 198, 210)
$projectLabel.Location = New-Object Drawing.Point(24, 84)
$projectLabel.AutoSize = $true
$header.Controls.Add($projectLabel)

$status = New-Object Windows.Forms.Label
$status.Text = '就绪'
$status.Font = New-Object Drawing.Font('Segoe UI Semibold', 11)
$status.ForeColor = [Drawing.Color]::FromArgb(120, 210, 160)
$status.Location = New-Object Drawing.Point(25, 128)
$status.AutoSize = $true
$form.Controls.Add($status)

$progress = New-Object Windows.Forms.ProgressBar
$progress.Location = New-Object Drawing.Point(25, 158)
$progress.Size = New-Object Drawing.Size(752, 13)
$progress.Style = 'Marquee'
$progress.MarqueeAnimationSpeed = 0
$form.Controls.Add($progress)

$logTitle = New-Object Windows.Forms.Label
$logTitle.Text = '构建日志'
$logTitle.Font = New-Object Drawing.Font('Segoe UI Semibold', 10)
$logTitle.Location = New-Object Drawing.Point(25, 188)
$logTitle.AutoSize = $true
$form.Controls.Add($logTitle)

$log = New-Object Windows.Forms.RichTextBox
$log.Location = New-Object Drawing.Point(25, 215)
$log.Size = New-Object Drawing.Size(752, 275)
$log.Anchor = 'Top, Bottom, Left, Right'
$log.BackColor = [Drawing.Color]::FromArgb(17, 19, 24)
$log.ForeColor = [Drawing.Color]::FromArgb(205, 215, 225)
$log.BorderStyle = 'FixedSingle'
$log.Font = New-Object Drawing.Font('Consolas', 9)
$log.ReadOnly = $true
$log.WordWrap = $false
$form.Controls.Add($log)

$buildButton = New-Object Windows.Forms.Button
$buildButton.Text = '开始构建'
$buildButton.Location = New-Object Drawing.Point(25, 515)
$buildButton.Size = New-Object Drawing.Size(125, 38)
$buildButton.Anchor = 'Bottom, Left'
$buildButton.FlatStyle = 'Flat'
$buildButton.FlatAppearance.BorderSize = 0
$buildButton.BackColor = [Drawing.Color]::FromArgb(65, 125, 235)
$buildButton.ForeColor = [Drawing.Color]::White
$buildButton.Font = New-Object Drawing.Font('Segoe UI Semibold', 10)
$form.Controls.Add($buildButton)

$openButton = New-Object Windows.Forms.Button
$openButton.Text = '打开 APK 输出目录'
$openButton.Location = New-Object Drawing.Point(162, 515)
$openButton.Size = New-Object Drawing.Size(155, 38)
$openButton.Anchor = 'Bottom, Left'
$openButton.FlatStyle = 'Flat'
$openButton.BackColor = [Drawing.Color]::FromArgb(53, 57, 68)
$openButton.ForeColor = [Drawing.Color]::White
$form.Controls.Add($openButton)

$clearButton = New-Object Windows.Forms.Button
$clearButton.Text = '清空日志'
$clearButton.Location = New-Object Drawing.Point(329, 515)
$clearButton.Size = New-Object Drawing.Size(95, 38)
$clearButton.Anchor = 'Bottom, Left'
$clearButton.FlatStyle = 'Flat'
$clearButton.BackColor = [Drawing.Color]::FromArgb(53, 57, 68)
$clearButton.ForeColor = [Drawing.Color]::White
$form.Controls.Add($clearButton)

$footer = New-Object Windows.Forms.Label
$footer.Text = '命令：.\gradlew.bat assembleDebug'
$footer.ForeColor = [Drawing.Color]::FromArgb(135, 145, 160)
$footer.Location = New-Object Drawing.Point(25, 565)
$footer.Anchor = 'Bottom, Left'
$footer.AutoSize = $true
$form.Controls.Add($footer)

$script:Process = $null
$script:Running = $false

function Add-Log([string]$Message) {
    if ($form.IsDisposed) { return }
    $log.AppendText($Message + [Environment]::NewLine)
    $log.SelectionStart = $log.TextLength
    $log.ScrollToCaret()
}

$buildButton.Add_Click({
    if ($script:Running) { return }
    if (-not (Test-Path -LiteralPath $Wrapper)) {
        [Windows.Forms.MessageBox]::Show(
            "当前目录未找到 gradlew.bat。请把本脚本放在项目根目录（与 gradlew.bat 同级）。",
            '找不到 Gradle Wrapper', 'OK', 'Warning'
        ) | Out-Null
        return
    }

    $script:Running = $true
    $buildButton.Enabled = $false
    $status.Text = '正在构建…'
    $status.ForeColor = [Drawing.Color]::FromArgb(120, 180, 255)
    $progress.MarqueeAnimationSpeed = 25
    Add-Log ''
    Add-Log ('=' * 68)
    Add-Log ("开始时间：$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
    Add-Log ('执行命令：.\gradlew.bat assembleDebug')
    Add-Log ('=' * 68)

    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = $env:ComSpec
    $psi.Arguments = '/d /c ""' + $Wrapper + '" assembleDebug"'
    $psi.WorkingDirectory = $ProjectDir
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $psi.StandardOutputEncoding = [Text.Encoding]::UTF8
    $psi.StandardErrorEncoding = [Text.Encoding]::UTF8

    $p = New-Object Diagnostics.Process
    $p.StartInfo = $psi
    $p.EnableRaisingEvents = $true

    $p.add_OutputDataReceived({
        param($sender, $e)
        if ($null -ne $e.Data) {
            $line = $e.Data
            $null = $form.BeginInvoke([Action]{ Add-Log $line })
        }
    })
    $p.add_ErrorDataReceived({
        param($sender, $e)
        if ($null -ne $e.Data) {
            $line = $e.Data
            $null = $form.BeginInvoke([Action]{ Add-Log $line })
        }
    })
    $p.add_Exited({
        param($sender, $e)
        $exitCode = $sender.ExitCode
        $null = $form.BeginInvoke([Action]{
            $script:Running = $false
            $buildButton.Enabled = $true
            $progress.MarqueeAnimationSpeed = 0
            $progress.Style = 'Blocks'
            $progress.Value = 100
            if ($exitCode -eq 0) {
                $status.Text = '构建成功'
                $status.ForeColor = [Drawing.Color]::FromArgb(120, 220, 155)
                Add-Log ''
                Add-Log '✓ BUILD SUCCESSFUL'
                $apk = Get-ChildItem -LiteralPath $OutputApkDir -Filter '*.apk' -File -ErrorAction SilentlyContinue |
                       Sort-Object LastWriteTime -Descending | Select-Object -First 1
                if ($apk) {
                    Add-Log ("APK：{0}" -f $apk.FullName)
                    Add-Log ("大小：{0:N2} MB" -f ($apk.Length / 1MB))
                } else {
                    Add-Log '构建已成功，但未在默认 app/build/outputs/apk/debug 目录找到 APK。'
                }
            } else {
                $status.Text = "构建失败（退出代码：$exitCode）"
                $status.ForeColor = [Drawing.Color]::FromArgb(255, 125, 125)
                Add-Log ''
                Add-Log "✗ BUILD FAILED  (Exit code: $exitCode)"
            }
            Add-Log ("结束时间：$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
            $script:Process = $null
        })
    })

    try {
        $script:Process = $p
        $null = $p.Start()
        $p.BeginOutputReadLine()
        $p.BeginErrorReadLine()
        Add-Log 'Gradle 进程已启动，正在接收输出…'
    } catch {
        $script:Running = $false
        $buildButton.Enabled = $true
        $progress.MarqueeAnimationSpeed = 0
        $status.Text = '启动失败'
        $status.ForeColor = [Drawing.Color]::FromArgb(255, 125, 125)
        Add-Log ("启动失败：{0}" -f $_.Exception.Message)
    }
})

$openButton.Add_Click({
    if (Test-Path -LiteralPath $OutputApkDir) {
        Start-Process explorer.exe -ArgumentList "`"$OutputApkDir`""
    } else {
        [Windows.Forms.MessageBox]::Show('尚未找到 APK 输出目录，请先完成一次构建。', '提示') | Out-Null
    }
})

$clearButton.Add_Click({ $log.Clear() })

$form.Add_FormClosing({
    if ($script:Running -and $script:Process) {
        $answer = [Windows.Forms.MessageBox]::Show(
            '构建仍在运行。确定关闭窗口并终止构建进程吗？',
            '确认退出', 'YesNo', 'Warning'
        )
        if ($answer -ne [Windows.Forms.DialogResult]::Yes) {
            $_.Cancel = $true
        } else {
            try { $script:Process.Kill() } catch {}
        }
    }
})

[void]$form.ShowDialog()
