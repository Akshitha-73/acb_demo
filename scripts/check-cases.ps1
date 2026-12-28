# Opens every case in the running app and reports any that fail. Read-only.
param([string]$BaseUrl = 'http://localhost:8080')
$cases = Invoke-RestMethod "$BaseUrl/api/cases"
$failed = @()
foreach ($case in $cases) {
    try {
        $opened = Invoke-RestMethod "$BaseUrl/api/cases/$($case.caseId)"
        if ($opened.caseNo -ne $case.caseNo) { $failed += "$($case.caseNo): opened $($opened.caseNo) instead" }
    } catch { $failed += "$($case.caseNo): $($_.Exception.Message)" }
}
$cases | Group-Object { if ($_.caseNo -like 'ACB/*') { 'ACB/...' } elseif ($_.caseNo -like 'DEMO-*') { 'DEMO-...' } else { 'Other' } } |
    ForEach-Object { "{0}: {1} cases" -f $_.Name, $_.Count }
"Opened {0} of {1} cases" -f ($cases.Count - $failed.Count), $cases.Count
$failed
if ($failed.Count -or -not $cases.Count) { exit 1 }
