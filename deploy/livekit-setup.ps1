$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
$window = New-Object Windows.Forms.Form
$window.Text = 'LooPzyy - LiveKit Cloud setup'
$window.ClientSize = New-Object Drawing.Size(530,310)
$window.StartPosition = 'CenterScreen'
$link = New-Object Windows.Forms.LinkLabel
$link.SetBounds(18,12,490,22)
$link.Text = 'Open LiveKit Cloud - use the same project for all three fields'
$link.Add_LinkClicked({ Start-Process 'https://cloud.livekit.io/' })
$window.Controls.Add($link)
function Add-LiveKitField($title,$top,$masked) {
    $label = New-Object Windows.Forms.Label
    $label.Text = $title
    $label.SetBounds(18,$top,490,21)
    $window.Controls.Add($label)
    $field = New-Object Windows.Forms.TextBox
    $field.SetBounds(18,($top+21),490,26)
    $field.UseSystemPasswordChar = $masked
    $window.Controls.Add($field)
    return $field
}
$project = Add-LiveKitField 'Project URL (wss://your-project.livekit.cloud)' 43 $false
$apiKey = Add-LiveKitField 'API key (not the project ID)' 99 $true
$secret = Add-LiveKitField 'API secret' 155 $true
$notice = New-Object Windows.Forms.Label
$notice.SetBounds(18,215,490,36)
$notice.Text = 'Saved encrypted for this Windows user and supplied to the Docker call service.'
$window.Controls.Add($notice)
$save = New-Object Windows.Forms.Button
$save.Text = 'Save locally'
$save.SetBounds(360,255,145,36)
$window.Controls.Add($save)
$save.Add_Click({
    $url = $project.Text.Trim().TrimEnd('/').ToLowerInvariant() -replace '^https://','wss://'
    if ($url -notmatch '^wss://[a-z0-9][a-z0-9-]*\.livekit\.cloud$') {
        $notice.Text = 'Enter the project WebSocket URL shown in Settings.'
        return
    }
    if ($apiKey.Text.Trim() -notmatch '^API[a-zA-Z0-9_-]+$' -or $secret.Text.Trim() -notmatch '^\S{16,}$') {
        $notice.Text = 'Paste just the key and secret, without quotes or LIVEKIT_ prefixes.'
        return
    }
    $folder = Join-Path $PSScriptRoot '../dist/ngrok'
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $values = @($url,$apiKey.Text.Trim(),$secret.Text.Trim()) | ForEach-Object {
        ConvertTo-SecureString $_ -AsPlainText -Force | ConvertFrom-SecureString
    }
    $values | Set-Content -Encoding ASCII -LiteralPath (Join-Path $folder 'livekit.dpapi')
    $apiKey.Clear()
    $secret.Clear()
    $window.Close()
})
$window.AcceptButton = $save
[void]$window.ShowDialog()
$window.Dispose()
