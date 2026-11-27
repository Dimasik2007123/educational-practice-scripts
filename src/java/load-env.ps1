param([string]$Path = '.env.kt4')

if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
    throw "Configuration file not found: $Path"
}
$allowed = @('KT4_DB_URL', 'KT4_TEST_DB_URL', 'KT4_DB_USER', 'KT4_DB_PASSWORD')
foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {
    $trimmed = $line.Trim()
    if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
    $parts = $line -split '=', 2
    if ($parts.Count -ne 2 -or $parts[0].Trim() -notin $allowed) {
        throw 'Configuration contains an unsupported or malformed key'
    }
    [Environment]::SetEnvironmentVariable($parts[0].Trim(), $parts[1].Trim(), 'Process')
}
