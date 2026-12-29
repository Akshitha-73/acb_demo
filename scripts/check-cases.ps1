# Opens every case in the running app and reports any that fail. Read-only.
# Signs in as the demo Director General, who can open every case, and asks for the password (not shown). 127.0.0.1 is much faster than localhost here.
param([string]$BaseUrl = 'http://127.0.0.1:8080', [string]$User = 'demo.dg')
$secret = [Net.NetworkCredential]::new('', (Read-Host "Password for $User" -AsSecureString)).Password
Invoke-RestMethod "$BaseUrl/api/auth/me" -SessionVariable session | Out-Null
$token = $session.Cookies.GetCookies($BaseUrl)['XSRF-TOKEN'].Value
try {
    Invoke-RestMethod "$BaseUrl/api/auth/login" -Method Post -Body @{username = $User; password = $secret} -Headers @{'X-XSRF-TOKEN' = $token} -WebSession $session | Out-Null
} catch { "Sign-in failed: $($_.ErrorDetails.Message)"; exit 1 }
$cases = Invoke-RestMethod "$BaseUrl/api/cases" -WebSession $session
$failed = @()
foreach ($case in $cases) {
    try {
        $opened = Invoke-RestMethod "$BaseUrl/api/cases/$($case.caseId)" -WebSession $session
        if ($opened.caseNo -ne $case.caseNo) { $failed += "$($case.caseNo): opened $($opened.caseNo) instead" }
    } catch { $failed += "$($case.caseNo): $($_.Exception.Message)" }
}
$cases | Group-Object { if ($_.caseNo -like 'ACB/*') { 'ACB/...' } elseif ($_.caseNo -like 'DEMO-*') { 'DEMO-...' } else { 'Other' } } |
    ForEach-Object { "{0}: {1} cases" -f $_.Name, $_.Count }
"Opened {0} of {1} cases" -f ($cases.Count - $failed.Count), $cases.Count
$failed
if ($failed.Count -or -not $cases.Count) { exit 1 }
