[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$apiRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$certificateDirectory = Join-Path $apiRoot '.certs'
$keyStorePath = Join-Path $certificateDirectory 'localhost.p12'
$certificatePath = Join-Path $certificateDirectory 'localhost.cer'
$envPath = Join-Path $apiRoot '.env'
$keytoolPath = (Get-Command keytool.exe -ErrorAction Stop).Source

if (Test-Path -LiteralPath $keyStorePath) {
    throw "Local keystore already exists: $keyStorePath. Existing certificates and passwords were preserved."
}

$passwordBytes = New-Object byte[] 32
$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $random.GetBytes($passwordBytes) } finally { $random.Dispose() }
$keyStorePassword = [BitConverter]::ToString($passwordBytes).Replace('-', '').ToLowerInvariant()
$previousPassword = $env:MALL_LOCAL_CERT_PASSWORD
$env:MALL_LOCAL_CERT_PASSWORD = $keyStorePassword
New-Item -ItemType Directory -Path $certificateDirectory -Force | Out-Null
try {
    & $keytoolPath -genkeypair -alias mall-local -keyalg RSA -keysize 2048 -validity 365 `
        -dname 'CN=localhost,O=Mall Platform Development' `
        -ext 'SAN=dns:localhost,ip:127.0.0.1,ip:::1' -ext 'EKU=serverAuth' -ext 'BC=ca:false' `
        -storetype PKCS12 -keystore $keyStorePath -storepass:env MALL_LOCAL_CERT_PASSWORD -noprompt
    if ($LASTEXITCODE -ne 0) { throw 'Local certificate generation failed.' }
    & $keytoolPath -exportcert -alias mall-local -keystore $keyStorePath `
        -storepass:env MALL_LOCAL_CERT_PASSWORD -file $certificatePath
    if ($LASTEXITCODE -ne 0) { throw 'Local certificate export failed.' }
} finally {
    $env:MALL_LOCAL_CERT_PASSWORD = $previousPassword
}

$envContent = if (Test-Path -LiteralPath $envPath) { [IO.File]::ReadAllText($envPath) } else { '' }
$values = [ordered]@{
    HTTPS_KEY_STORE = 'file:' + $keyStorePath.Replace('\', '/')
    HTTPS_KEY_STORE_PASSWORD = $keyStorePassword
    HTTPS_KEY_STORE_TYPE = 'PKCS12'
    HTTPS_KEY_ALIAS = 'mall-local'
}
foreach ($entry in $values.GetEnumerator()) {
    $pattern = '(?m)^' + [regex]::Escape($entry.Key) + '=.*$'
    $line = $entry.Key + '=' + $entry.Value
    if ([regex]::IsMatch($envContent, $pattern)) {
        $replacement = $line
        $envContent = [regex]::Replace($envContent, $pattern, [System.Text.RegularExpressions.MatchEvaluator]{ param($match) $replacement })
    } else {
        if ($envContent.Length -gt 0 -and -not $envContent.EndsWith("`n")) { $envContent += "`r`n" }
        $envContent += $line + "`r`n"
    }
}
[IO.File]::WriteAllText($envPath, $envContent, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "Generated localhost certificate: $certificatePath"
Write-Output 'Keystore settings were saved to api/.env. The HTTPS profile and certificate trust were not enabled automatically.'
Write-Output 'Next steps: docs/http-protocols.md'
