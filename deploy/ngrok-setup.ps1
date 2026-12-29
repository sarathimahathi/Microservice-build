$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
$window = New-Object Windows.Forms.Form
$window.Text = 'LooPzyy - ngrok setup'
$window.ClientSize = New-Object Drawing.Size(510,225)
$window.StartPosition = 'CenterScreen'
$window.TopMost = $true
function Add-NgrokField($title, $top, $url) {
    $link = New-Object Windows.Forms.LinkLabel
    $link.Text = $title
    $link.SetBounds(20,$top,460,22)
    $link.Tag = $url
    $link.Add_LinkClicked({ Start-Process $this.Tag })
    $window.Controls.Add($link)
    $field = New-Object Windows.Forms.TextBox
    $field.SetBounds(20,($top+24),465,26)
    $window.Controls.Add($field)
    return $field
}
$domain = Add-NgrokField '1. Open ngrok Domains and paste your assigned hostname below' 14 'https://dashboard.ngrok.com/domains'
$token = Add-NgrokField '2. Open Your Authtoken and paste only the token below' 77 'https://dashboard.ngrok.com/get-started/your-authtoken'
$token.UseSystemPasswordChar = $true
$save = New-Object Windows.Forms.Button
$save.Text = 'Save locally'
$save.SetBounds(340,173,145,34)
$window.Controls.Add($save)
$notice = New-Object Windows.Forms.Label
$notice.Text = 'Protected by your Windows account. No tunnel starts here.'
$notice.SetBounds(20,142,470,24)
$window.Controls.Add($notice)
$save.Add_Click({
    $name = $domain.Text.Trim().ToLowerInvariant() -replace '^https://','' -replace '/$',''
    if ($name -notmatch '^[a-z0-9][a-z0-9-]{0,62}.ngrok(-free)?.(dev|app)$' -or $token.Text.Trim() -notmatch '^[a-zA-Z0-9_.-]{16,}$') {
        $notice.Text = 'Check the assigned ngrok domain and token. Paste only the token.'
        return
    }
    $folder = Join-Path $PSScriptRoot '../dist/ngrok'
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $encrypted = ConvertTo-SecureString $token.Text.Trim() -AsPlainText -Force | ConvertFrom-SecureString
    @($name,$encrypted) | Set-Content -Encoding ASCII -LiteralPath (Join-Path $folder 'account.dpapi')
    $token.Clear()
    $window.Close()
})
$window.AcceptButton = $save
[void]$window.ShowDialog()
$window.Dispose()
