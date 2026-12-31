[CmdletBinding()]
param(
    # The phone's Wi-Fi address, shown in the app under Settings, Ollama. Then only that phone can reach Ollama.
    [Net.IPAddress]$Phone,
    [switch]$Remove
)

$ErrorActionPreference = "Stop"
$ruleName = "Natter-Ollama-Local-WiFi"
$ollamaHost = "0.0.0.0:11434"

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]::new($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Run PowerShell as Administrator, then run this script again. No changes were made."
}

function Send-EnvironmentChange {
    if (-not ("NatterEnvironmentBroadcast" -as [type])) {
        Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class NatterEnvironmentBroadcast {
    [DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
    public static extern IntPtr SendMessageTimeout(
        IntPtr hWnd, UInt32 Msg, IntPtr wParam, string lParam,
        UInt32 fuFlags, UInt32 uTimeout, out IntPtr lpdwResult);
}
"@
    }

    $result = [IntPtr]::Zero
    [void][NatterEnvironmentBroadcast]::SendMessageTimeout(
        [IntPtr]0xffff,
        [uint32]0x001A,
        [IntPtr]::Zero,
        "Environment",
        [uint32]0x0002,
        [uint32]5000,
        [ref]$result
    )
}

if ($Remove) {
    Get-NetFirewallRule -Name $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule

    $currentUserHost = [Environment]::GetEnvironmentVariable("OLLAMA_HOST", "User")
    if ($currentUserHost -eq $ollamaHost) {
        [Environment]::SetEnvironmentVariable("OLLAMA_HOST", $null, "User")
        Send-EnvironmentChange
        Write-Host "Removed this script's OLLAMA_HOST setting."
    } elseif ($currentUserHost) {
        Write-Host "Kept your existing OLLAMA_HOST setting: $currentUserHost"
    } else {
        Write-Host "No user-level OLLAMA_HOST setting to remove."
    }

    Write-Host "Removed the Natter private-network firewall rule, if it existed."
    return
}

$currentUserHost = [Environment]::GetEnvironmentVariable("OLLAMA_HOST", "User")
if ($currentUserHost -and $currentUserHost -ne $ollamaHost) {
    throw "OLLAMA_HOST is already set to '$currentUserHost'. Review that setting before replacing it; no changes were made."
}

$allowed = "LocalSubnet"
if ($Phone) {
    if ("$Phone" -notmatch '^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)') { throw "$Phone is not an address on a home network. No changes were made." }
    $allowed = "$Phone"
}

# This rule only permits TCP 11434 from the phone, or from the local subnet when no phone is given, while Windows
# is using the Private profile. It does not create a rule for Public networks.
Get-NetFirewallRule -Name $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule `
    -Name $ruleName `
    -DisplayName "Natter - Ollama on trusted local Wi-Fi" `
    -Direction Inbound `
    -Action Allow `
    -Protocol TCP `
    -LocalPort 11434 `
    -RemoteAddress $allowed `
    -Profile Private | Out-Null

[Environment]::SetEnvironmentVariable("OLLAMA_HOST", $ollamaHost, "User")
Send-EnvironmentChange

Write-Host "Configured OLLAMA_HOST=$ollamaHost for your Windows user."
if ($Phone) {
    Write-Host "Added a firewall rule for TCP 11434 from $Phone only, on Private networks only."
    Write-Host "If the phone stops connecting, its address may have changed: look it up in the app and run this again."
    $wider = @(Get-NetFirewallRule -Direction Inbound -Action Allow -Enabled True -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne $ruleName -and $_.DisplayName -like "*ollama*" })
    foreach ($rule in $wider) { Write-Warning "Another rule, '$($rule.DisplayName)', may still let other devices reach Ollama. Check it in Windows Defender Firewall." }
} else {
    Write-Host "Added a firewall rule for TCP 11434 from the local subnet on Private networks only."
    Write-Host "To let in only your phone, run this again with -Phone and the address the app shows under Settings, Ollama."
}
Write-Host "Next: quit Ollama from its system-tray menu, then reopen Ollama from Start."
Write-Host "Use only a trusted home Wi-Fi network. Never expose port 11434 to the public internet."

$activeConfigurations = @(Get-NetIPConfiguration | Where-Object {
    $_.NetAdapter.Status -eq "Up" -and $_.IPv4DefaultGateway
})
if ($activeConfigurations.Count -gt 0) {
    Write-Host "Active network addresses (use the Wi-Fi address shared with your phone):"
    foreach ($configuration in $activeConfigurations) {
        $addresses = @($configuration.IPv4Address | ForEach-Object { $_.IPAddress }) -join ", "
        Write-Host "  $($configuration.InterfaceAlias): $addresses"
    }
}

$profiles = @(Get-NetConnectionProfile -ErrorAction SilentlyContinue)
$publicProfiles = @($profiles | Where-Object { $_.NetworkCategory -eq "Public" })
if ($publicProfiles.Count -gt 0) {
    Write-Warning "A network is marked Public. The Natter firewall rule will work only on a trusted network marked Private. Change the profile only for a network you trust."
}
