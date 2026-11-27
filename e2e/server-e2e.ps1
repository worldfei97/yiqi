param(
    [string]$ServerUrl = '',
    [ValidateSet('1', '2', '3', '4', 'all')]
    [string]$Tier = 'all'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($ServerUrl)) {
    [Console]::Error.WriteLine('ERROR: -ServerUrl is required (for example http://127.0.0.1:8080).')
    exit 1
}

$BaseUrl = $ServerUrl.TrimEnd('/')
$UnfiledListUuid = '7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e'
$FixturesDir = Join-Path $PSScriptRoot 'fixtures'
$SampleWavPath = Join-Path $FixturesDir 'sample-16k-mono.wav'

Add-Type -AssemblyName System.Net.Http
$script:HttpClient = New-Object System.Net.Http.HttpClient
$script:HttpClient.Timeout = [TimeSpan]::FromSeconds(30)

$script:Passed = 0
$script:Failed = 0
$script:Failures = New-Object System.Collections.Generic.List[string]

function Get-Sha256Hex {
    param([byte[]]$Bytes)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $hash = $sha.ComputeHash($Bytes)
        return ([BitConverter]::ToString($hash)).Replace('-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Get-Prop {
    param(
        $Object,
        [string]$Name
    )
    if ($null -eq $Object) { return $null }
    $prop = $Object.PSObject.Properties[$Name]
    if ($null -eq $prop) { return $null }
    return $prop.Value
}

function Get-JsonArray {
    param(
        $Object,
        [string]$Name
    )
    $val = Get-Prop -Object $Object -Name $Name
    if ($null -eq $val) { return @() }
    return @($val)
}

function Assert-True {
    param(
        [bool]$Condition,
        [string]$Message
    )
    if (-not $Condition) {
        throw "Assertion failed: $Message"
    }
}

function Assert-Equal {
    param(
        $Expected,
        $Actual,
        [string]$Message
    )
    if ($Expected -ne $Actual) {
        throw "Assertion failed ($Message): expected '$Expected', got '$Actual'"
    }
}

function Invoke-ApiJson {
    param(
        [string]$Method,
        [string]$Path,
        $Body = $null,
        [string]$Token = ''
    )
    $uri = "$BaseUrl$Path"
    $httpMethod = New-Object System.Net.Http.HttpMethod($Method)
    $request = New-Object System.Net.Http.HttpRequestMessage($httpMethod, $uri)
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $request.Headers.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue('Bearer', $Token)
    }
    if ($null -ne $Body) {
        $jsonText = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Depth 20 -Compress }
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        $request.Content = New-Object System.Net.Http.StringContent($jsonText, $utf8NoBom, 'application/json')
    }

    $response = $script:HttpClient.SendAsync($request).Result
    try {
        $status = [int]$response.StatusCode
        $raw = $response.Content.ReadAsStringAsync().Result
        $parsed = $null
        if (-not [string]::IsNullOrWhiteSpace($raw)) {
            try {
                $parsed = $raw | ConvertFrom-Json
            } catch {
                $parsed = $null
            }
        }
        return @{
            Status = $status
            Raw    = $raw
            Json   = $parsed
        }
    } finally {
        $response.Dispose()
        $request.Dispose()
    }
}

function Invoke-ApiBinaryPut {
    param(
        [string]$Path,
        [byte[]]$Bytes,
        [string]$Token = ''
    )
    $uri = "$BaseUrl$Path"
    $request = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Put, $uri)
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $request.Headers.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue('Bearer', $Token)
    }
    $content = New-Object System.Net.Http.ByteArrayContent(, $Bytes)
    $content.Headers.ContentType = New-Object System.Net.Http.Headers.MediaTypeHeaderValue('application/octet-stream')
    $request.Content = $content

    $response = $script:HttpClient.SendAsync($request).Result
    try {
        $status = [int]$response.StatusCode
        $raw = $response.Content.ReadAsStringAsync().Result
        $parsed = $null
        if (-not [string]::IsNullOrWhiteSpace($raw)) {
            try { $parsed = $raw | ConvertFrom-Json } catch { $parsed = $null }
        }
        return @{
            Status = $status
            Raw    = $raw
            Json   = $parsed
        }
    } finally {
        $response.Dispose()
        $request.Dispose()
    }
}

function Invoke-ApiBinaryGet {
    param(
        [string]$Path,
        [string]$Token = ''
    )
    $uri = "$BaseUrl$Path"
    $request = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Get, $uri)
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $request.Headers.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue('Bearer', $Token)
    }

    $response = $script:HttpClient.SendAsync($request).Result
    try {
        $status = [int]$response.StatusCode
        $bytes = $response.Content.ReadAsByteArrayAsync().Result
        return @{
            Status = $status
            Bytes  = $bytes
        }
    } finally {
        $response.Dispose()
        $request.Dispose()
    }
}

function New-RunEmail {
    param([string]$Prefix)
    $id = ([Guid]::NewGuid().ToString('N')).Substring(0, 12)
    return "${Prefix}_${id}@yiqi.test"
}

function Register-Account {
    param(
        [string]$Email,
        [string]$Password,
        [string]$DeviceId,
        [string]$DeviceName
    )
    $res = Invoke-ApiJson -Method 'POST' -Path '/api/v1/auth/register' -Body @{
        email       = $Email
        password    = $Password
        device_id   = $DeviceId
        device_name = $DeviceName
    }
    Assert-True ($res.Status -eq 200 -or $res.Status -eq 201) "register status expected 200/201, got $($res.Status): $($res.Raw)"
    Assert-True (-not [string]::IsNullOrWhiteSpace((Get-Prop $res.Json 'access_token'))) 'register missing access_token'
    Assert-True (-not [string]::IsNullOrWhiteSpace((Get-Prop $res.Json 'refresh_token'))) 'register missing refresh_token'
    Assert-True ($null -ne (Get-Prop $res.Json 'account_id')) 'register missing account_id'
    return $res.Json
}

function Login-Account {
    param(
        [string]$Email,
        [string]$Password,
        [string]$DeviceId,
        [string]$DeviceName
    )
    $res = Invoke-ApiJson -Method 'POST' -Path '/api/v1/auth/login' -Body @{
        email       = $Email
        password    = $Password
        device_id   = $DeviceId
        device_name = $DeviceName
    }
    Assert-Equal 200 $res.Status "login failed: $($res.Raw)"
    Assert-True (-not [string]::IsNullOrWhiteSpace((Get-Prop $res.Json 'access_token'))) 'login missing access_token'
    Assert-True (-not [string]::IsNullOrWhiteSpace((Get-Prop $res.Json 'refresh_token'))) 'login missing refresh_token'
    return $res.Json
}

function Push-Changes {
    param(
        [string]$Token,
        [string]$DeviceId,
        [array]$Changes
    )
    $res = Invoke-ApiJson -Method 'POST' -Path '/api/v1/sync/push' -Token $Token -Body @{
        device_id = $DeviceId
        changes   = @($Changes)
    }
    Assert-Equal 200 $res.Status "sync/push failed: $($res.Raw)"
    Assert-True ($null -ne (Get-Prop $res.Json 'latest_seq')) 'push response missing latest_seq'
    return $res.Json
}

function Pull-All {
    param(
        [string]$Token,
        [long]$SinceSeq = 0,
        [int]$Limit = 500
    )
    $cursor = $SinceSeq
    $all = New-Object System.Collections.Generic.List[object]
    $pages = 0
    for ($iter = 0; $iter -lt 100; $iter++) {
        $res = Invoke-ApiJson -Method 'GET' -Path "/api/v1/sync/pull?since_seq=$cursor&limit=$Limit" -Token $Token
        Assert-Equal 200 $res.Status "sync/pull failed: $($res.Raw)"
        $pages++
        $changes = @(Get-JsonArray -Object $res.Json -Name 'changes')
        foreach ($c in $changes) {
            if ($null -ne $c) { $all.Add($c) }
        }
        $latestSeq = [long](Get-Prop $res.Json 'latest_seq')
        $hasMore = [bool](Get-Prop $res.Json 'has_more')
        if (-not $hasMore) {
            return @{
                LatestSeq = $latestSeq
                Pages     = $pages
                Changes   = @($all.ToArray())
            }
        }
        Assert-True ($latestSeq -gt $cursor) "pull pagination did not advance cursor ($cursor -> $latestSeq)"
        $cursor = $latestSeq
    }
    throw 'Pull-All exceeded 100 pages'
}

function Invoke-TestCase {
    param(
        [string]$Id,
        [string]$Title,
        [scriptblock]$Action
    )
    try {
        & $Action
        $script:Passed++
        Write-Host "[PASS] $Id - $Title"
    } catch {
        $script:Failed++
        $msg = "$Id - $Title :: $($_.Exception.Message)"
        $script:Failures.Add($msg)
        Write-Host "[FAIL] $msg"
    }
}

$runTier1 = ($Tier -eq '1' -or $Tier -eq 'all')
$runTier2 = ($Tier -eq '2' -or $Tier -eq 'all')
$runTier3 = ($Tier -eq '3' -or $Tier -eq 'all')
$runTier4 = ($Tier -eq '4' -or $Tier -eq 'all')

Write-Host "Running :server HTTP E2E against $BaseUrl (Tier=$Tier)"

if ($runTier1) {
    Invoke-TestCase -Id 'T1-7.1' -Title 'Register, Login, Device List, and Device Revoke' -Action {
        $email = New-RunEmail 't1_7_1'
        $pw = 'YiqiPass!2026'
        $reg = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Pixel 9'
        Assert-Equal $email (Get-Prop $reg 'email') 'registered email'

        $login = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Windows 11 Desktop'
        Assert-Equal (Get-Prop $reg 'account_id') (Get-Prop $login 'account_id') 'account_id match'

        $devRes = Invoke-ApiJson -Method 'GET' -Path '/api/v1/auth/devices' -Token $reg.access_token
        Assert-Equal 200 $devRes.Status "GET devices failed: $($devRes.Raw)"
        $devices = @(Get-JsonArray -Object $devRes.Json -Name 'devices')
        Assert-Equal 2 $devices.Count 'device count before revoke'
        $androidEntry = $devices | Where-Object { $_.device_id -eq 'android-dev' } | Select-Object -First 1
        $desktopEntry = $devices | Where-Object { $_.device_id -eq 'desktop-dev' } | Select-Object -First 1
        Assert-True ($null -ne $androidEntry) 'android-dev present'
        Assert-True ($null -ne $desktopEntry) 'desktop-dev present'
        Assert-True ([bool]$androidEntry.current) 'android-dev marked current=true'
        Assert-True (-not [bool]$desktopEntry.current) 'desktop-dev marked current=false'

        $delRes = Invoke-ApiJson -Method 'DELETE' -Path '/api/v1/auth/devices/desktop-dev' -Token $reg.access_token
        Assert-Equal 200 $delRes.Status "DELETE device failed: $($delRes.Raw)"
        Assert-True ([bool](Get-Prop $delRes.Json 'ok')) 'delete device ok=true'

        $devResAfter = Invoke-ApiJson -Method 'GET' -Path '/api/v1/auth/devices' -Token $reg.access_token
        Assert-Equal 200 $devResAfter.Status 'GET devices after revoke'
        $devicesAfter = @(Get-JsonArray -Object $devResAfter.Json -Name 'devices')
        Assert-Equal 1 $devicesAfter.Count 'device count after revoke'
        Assert-Equal 'android-dev' $devicesAfter[0].device_id 'remaining device'
    }

    Invoke-TestCase -Id 'T1-7.2' -Title '4-Domain Push/Pull Roundtrip Across 2 Devices' -Action {
        $email = New-RunEmail 't1_7_2'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $d = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop'
        $now = 1764000000000L

        $ideaUuid = [Guid]::NewGuid().ToString()
        $habitUuid = [Guid]::NewGuid().ToString()
        $habitLogUuid = [Guid]::NewGuid().ToString()
        $pushA = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{
                table = 'ideas'; uuid = $ideaUuid; updated_at = $now; deleted = 0
                data = @{ content = 'Voice idea from Android'; created = $now }
            },
            @{
                table = 'habits'; uuid = $habitUuid; updated_at = $now; deleted = 0
                data = @{
                    title = 'Drink Water'; description = '8 cups'; icon = 1; color = 4282874344
                    period_tag = 1; freq_type = 1; freq_value = 1; target_count = 8; unit = 'cup'
                    remind_time = 540; start_date = 20261125; archived = 0; sort = 0; created = $now
                }
            },
            @{
                table = 'habit_logs'; uuid = $habitLogUuid; updated_at = $now; deleted = 0
                data = @{ habit_uuid = $habitUuid; log_date = 20261125; count = 3; memo = 'morning'; created = $now }
            }
        )
        Assert-Equal 3 @(Get-JsonArray -Object $pushA -Name 'accepted').Count 'pushA accepted count'
        Assert-Equal 0 @(Get-JsonArray -Object $pushA -Name 'rejected').Count 'pushA rejected count'

        $pullD = Pull-All -Token $d.access_token -SinceSeq 0 -Limit 500
        $uuidsD = @($pullD.Changes | ForEach-Object { $_.uuid })
        Assert-True ($uuidsD -contains $ideaUuid) 'desktop pulled idea'
        Assert-True ($uuidsD -contains $habitUuid) 'desktop pulled habit'
        Assert-True ($uuidsD -contains $habitLogUuid) 'desktop pulled habit_log'

        $listUuid = [Guid]::NewGuid().ToString()
        $taskUuid = [Guid]::NewGuid().ToString()
        $noteUuid = [Guid]::NewGuid().ToString()
        $t2 = $now + 5000
        $pushD = Push-Changes -Token $d.access_token -DeviceId 'desktop-dev' -Changes @(
            @{
                table = 'lists'; uuid = $listUuid; updated_at = $t2; deleted = 0
                data = @{ name = 'Work'; color = 4282874344; icon = 2; grp = ''; sort = 0; pin = 0; default_kind = 2 }
            },
            @{
                table = 'tasks'; uuid = $taskUuid; updated_at = $t2; deleted = 0
                data = @{ title = 'Review PR'; note = 'Check tests'; due = ($t2 + 3600000); end = $null; priority = 3; done = 0; completed = $null; created = $t2 }
            },
            @{
                table = 'notes'; uuid = $noteUuid; updated_at = $t2; deleted = 0
                data = @{ list_uuid = $listUuid; title = 'Spec'; body = '# Heading'; body_format = 'markdown'; pin = 1; url = $null; created = $t2; updated = $t2 }
            }
        )
        Assert-Equal 3 @(Get-JsonArray -Object $pushD -Name 'accepted').Count 'pushD accepted count'

        $pullA = Pull-All -Token $a.access_token -SinceSeq ([long]$pushA.latest_seq) -Limit 500
        $uuidsA = @($pullA.Changes | ForEach-Object { $_.uuid })
        Assert-True ($uuidsA -contains $listUuid) 'android pulled list'
        Assert-True ($uuidsA -contains $taskUuid) 'android pulled task'
        Assert-True ($uuidsA -contains $noteUuid) 'android pulled note'
    }

    Invoke-TestCase -Id 'T1-7.3' -Title 'UUID-FK Preservation and Monotonic server_seq Paging' -Action {
        $email = New-RunEmail 't1_7_3'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $d = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop'
        $now = 1764000100000L

        $listUuid = [Guid]::NewGuid().ToString()
        $noteUuid = [Guid]::NewGuid().ToString()
        $taskUuid = [Guid]::NewGuid().ToString()
        $sub1Uuid = [Guid]::NewGuid().ToString()
        $sub2Uuid = [Guid]::NewGuid().ToString()
        $remUuid = [Guid]::NewGuid().ToString()

        $pushRes = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'lists'; uuid = $listUuid; updated_at = $now; deleted = 0; data = @{ name = 'Projects'; color = 4282874344; icon = 0; grp = ''; sort = 0; pin = 0; default_kind = 2 } },
            @{ table = 'notes'; uuid = $noteUuid; updated_at = $now; deleted = 0; data = @{ list_uuid = $listUuid; title = 'Plan'; body = 'Body'; body_format = 'markdown'; pin = 0; url = $null; created = $now; updated = $now } },
            @{ table = 'tasks'; uuid = $taskUuid; updated_at = $now; deleted = 0; data = @{ title = 'Ship v1.0'; note = ''; due = ($now + 7200000); end = $null; priority = 2; done = 0; completed = $null; created = $now } },
            @{ table = 'subs'; uuid = $sub1Uuid; updated_at = $now; deleted = 0; data = @{ task_uuid = $taskUuid; title = 'Sub 1'; done = 0; sort = 0 } },
            @{ table = 'subs'; uuid = $sub2Uuid; updated_at = $now; deleted = 0; data = @{ task_uuid = $taskUuid; title = 'Sub 2'; done = 1; sort = 1 } },
            @{ table = 'reminders'; uuid = $remUuid; updated_at = $now; deleted = 0; data = @{ task_uuid = $taskUuid; minutes = 15; snooze = $null } }
        )
        Assert-Equal 6 @(Get-JsonArray -Object $pushRes -Name 'accepted').Count '6 rows accepted'

        $paged = Pull-All -Token $d.access_token -SinceSeq 0 -Limit 2
        Assert-True ($paged.Pages -ge 3) "expected >= 3 pages with limit=2 for 6 items, got $($paged.Pages)"
        Assert-Equal 6 $paged.Changes.Count 'total pulled items'

        $prevSeq = 0L
        $seen = New-Object System.Collections.Generic.HashSet[string]
        foreach ($chg in $paged.Changes) {
            $seq = [long]$chg.server_seq
            Assert-True ($seq -gt $prevSeq) "server_seq not strictly increasing ($prevSeq -> $seq)"
            $prevSeq = $seq
            Assert-True ($seen.Add("$($chg.table):$($chg.uuid)")) "duplicate row returned: $($chg.table):$($chg.uuid)"
        }

        $pulledNote = $paged.Changes | Where-Object { $_.uuid -eq $noteUuid } | Select-Object -First 1
        $pulledSub1 = $paged.Changes | Where-Object { $_.uuid -eq $sub1Uuid } | Select-Object -First 1
        $pulledRem = $paged.Changes | Where-Object { $_.uuid -eq $remUuid } | Select-Object -First 1
        Assert-True ($null -ne $pulledNote) 'pulledNote present'
        Assert-True ($null -ne $pulledSub1) 'pulledSub1 present'
        Assert-True ($null -ne $pulledRem) 'pulledRem present'
        Assert-Equal $listUuid $pulledNote.data.list_uuid 'note.list_uuid preserved'
        Assert-Equal $taskUuid $pulledSub1.data.task_uuid 'sub.task_uuid preserved'
        Assert-Equal $taskUuid $pulledRem.data.task_uuid 'reminder.task_uuid preserved'
    }

    Invoke-TestCase -Id 'T1-7.4' -Title 'Media exists + PUT + GET + SHA-256 Deduplication' -Action {
        Assert-True (Test-Path $SampleWavPath) "missing fixture $SampleWavPath"
        $email = New-RunEmail 't1_7_4'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'

        $wavBytes = [System.IO.File]::ReadAllBytes($SampleWavPath)
        $uniqueTag = [System.Text.Encoding]::UTF8.GetBytes("e2e-run-$([Guid]::NewGuid().ToString('N'))")
        $payload = New-Object byte[] ($wavBytes.Length + $uniqueTag.Length)
        [Array]::Copy($wavBytes, 0, $payload, 0, $wavBytes.Length)
        [Array]::Copy($uniqueTag, 0, $payload, $wavBytes.Length, $uniqueTag.Length)
        $sha = Get-Sha256Hex -Bytes $payload

        $ex1 = Invoke-ApiJson -Method 'POST' -Path '/api/v1/media/exists' -Token $a.access_token -Body @{ sha256s = @($sha) }
        Assert-Equal 200 $ex1.Status "media/exists 1 failed: $($ex1.Raw)"
        $ex1Missing = @(Get-JsonArray -Object $ex1.Json -Name 'missing')
        $ex1Existing = @(Get-JsonArray -Object $ex1.Json -Name 'existing')
        Assert-True ($ex1Missing -contains $sha) 'new hash should be in missing'
        Assert-True (-not ($ex1Existing -contains $sha)) 'new hash should not be in existing'

        $putRes = Invoke-ApiBinaryPut -Path "/api/v1/media/$sha" -Bytes $payload -Token $a.access_token
        Assert-Equal 200 $putRes.Status "media PUT failed: $($putRes.Raw)"
        Assert-Equal $sha (Get-Prop $putRes.Json 'sha256') 'PUT returned sha256'
        Assert-Equal $payload.Length ([int](Get-Prop $putRes.Json 'size')) 'PUT returned size'

        $ex2 = Invoke-ApiJson -Method 'POST' -Path '/api/v1/media/exists' -Token $a.access_token -Body @{ sha256s = @($sha) }
        Assert-Equal 200 $ex2.Status "media/exists 2 failed: $($ex2.Raw)"
        $ex2Existing = @(Get-JsonArray -Object $ex2.Json -Name 'existing')
        $ex2Missing = @(Get-JsonArray -Object $ex2.Json -Name 'missing')
        Assert-True ($ex2Existing -contains $sha) 'uploaded hash should be in existing'
        Assert-True (-not ($ex2Missing -contains $sha)) 'uploaded hash should not be in missing'

        $getRes = Invoke-ApiBinaryGet -Path "/api/v1/media/$sha" -Token $a.access_token
        Assert-Equal 200 $getRes.Status 'media GET failed'
        Assert-Equal $payload.Length $getRes.Bytes.Length 'downloaded byte length'
        Assert-Equal $sha (Get-Sha256Hex -Bytes $getRes.Bytes) 'downloaded sha256 match'
    }

    Invoke-TestCase -Id 'T1-7.5' -Title 'Token Refresh and Revoked Device 401/403 Enforcement' -Action {
        $email = New-RunEmail 't1_7_5'
        $pw = 'YiqiPass!2026'
        $primary = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $temp = Login-Account -Email $email -Password $pw -DeviceId 'temp-dev' -DeviceName 'Temp Device'

        $refRes = Invoke-ApiJson -Method 'POST' -Path '/api/v1/auth/refresh' -Body @{
            refresh_token = $temp.refresh_token
            device_id     = 'temp-dev'
        }
        Assert-Equal 200 $refRes.Status "auth/refresh failed: $($refRes.Raw)"
        $newAccess = Get-Prop $refRes.Json 'access_token'
        $newRefresh = Get-Prop $refRes.Json 'refresh_token'
        Assert-True (-not [string]::IsNullOrWhiteSpace($newAccess)) 'refreshed access_token present'
        Assert-True (-not [string]::IsNullOrWhiteSpace($newRefresh)) 'refreshed refresh_token present'

        $devCheck = Invoke-ApiJson -Method 'GET' -Path '/api/v1/auth/devices' -Token $newAccess
        Assert-Equal 200 $devCheck.Status 'refreshed token accepted by /auth/devices'

        $revRes = Invoke-ApiJson -Method 'DELETE' -Path '/api/v1/auth/devices/temp-dev' -Token $primary.access_token
        Assert-Equal 200 $revRes.Status 'primary revoked temp-dev'

        $pullRevoked = Invoke-ApiJson -Method 'GET' -Path '/api/v1/sync/pull?since_seq=0&limit=10' -Token $newAccess
        Assert-True ($pullRevoked.Status -eq 401 -or $pullRevoked.Status -eq 403) "revoked access token expected 401/403, got $($pullRevoked.Status)"

        $refRevoked = Invoke-ApiJson -Method 'POST' -Path '/api/v1/auth/refresh' -Body @{
            refresh_token = $newRefresh
            device_id     = 'temp-dev'
        }
        Assert-True ($refRevoked.Status -eq 401 -or $refRevoked.Status -eq 403) "revoked refresh token expected 401/403, got $($refRevoked.Status)"
    }
}

if ($runTier2) {
    Invoke-TestCase -Id 'T2-7.1' -Title 'Client Clock Skew Protection via Monotonic server_seq' -Action {
        $email = New-RunEmail 't2_7_1'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $b = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop (Skewed)'

        $u1 = [Guid]::NewGuid().ToString()
        $u2 = [Guid]::NewGuid().ToString()

        $p1 = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'ideas'; uuid = $u1; updated_at = 2000000L; deleted = 0; data = @{ content = 'Future clock idea'; created = 2000000L } }
        )
        $seq1 = [long]$p1.latest_seq

        $p2 = Push-Changes -Token $b.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'ideas'; uuid = $u2; updated_at = 1000000L; deleted = 0; data = @{ content = 'Skewed past clock idea'; created = 1000000L } }
        )
        $seq2 = [long]$p2.latest_seq
        Assert-True ($seq2 -gt $seq1) "expected seq2 > seq1 ($seq2 vs $seq1)"

        $pullA = Pull-All -Token $a.access_token -SinceSeq $seq1 -Limit 100
        $uuids = @($pullA.Changes | ForEach-Object { $_.uuid })
        Assert-True ($uuids -contains $u2) 'Device A must pull skewed Device B row via since_seq'
    }

    Invoke-TestCase -Id 'T2-7.2' -Title 'Conflict Matrix: Delete/Resurrection LWW & habit_logs MAX(count)' -Action {
        $email = New-RunEmail 't2_7_2'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $b = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop'

        # Part A: Delete vs stale edit vs newer edit resurrection
        $ideaUuid = [Guid]::NewGuid().ToString()
        $null = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'ideas'; uuid = $ideaUuid; updated_at = 2000L; deleted = 0; data = @{ content = 'v1'; created = 2000L } }
        )
        $null = Push-Changes -Token $b.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'ideas'; uuid = $ideaUuid; updated_at = 3000L; deleted = 3000L; data = @{ content = 'v1'; created = 2000L } }
        )
        $stalePush = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'ideas'; uuid = $ideaUuid; updated_at = 2500L; deleted = 0; data = @{ content = 'stale'; created = 2000L } }
        )
        $rejected = @(Get-JsonArray -Object $stalePush -Name 'rejected')
        Assert-Equal 1 $rejected.Count 'stale edit after delete must be rejected'
        Assert-Equal $ideaUuid $rejected[0].uuid 'rejected uuid match'
        Assert-Equal 3000L ([long]$rejected[0].deleted) 'rejected carries server tombstone'

        $resurrectPush = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'ideas'; uuid = $ideaUuid; updated_at = 4000L; deleted = 0; data = @{ content = 'resurrected'; created = 2000L } }
        )
        Assert-Equal 1 @(Get-JsonArray -Object $resurrectPush -Name 'accepted').Count 'newer edit resurrects deleted row'

        # Part B: habit_logs same-second (<1000ms) MAX(count) merge in both arrival orders
        $h1Uuid = [Guid]::NewGuid().ToString()
        $h2Uuid = [Guid]::NewGuid().ToString()
        $l1Uuid = [Guid]::NewGuid().ToString()
        $l2Uuid = [Guid]::NewGuid().ToString()
        $l2bUuid = [Guid]::NewGuid().ToString()
        $tBase = 1764000200000L

        $null = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'habits'; uuid = $h1Uuid; updated_at = 1000L; deleted = 0; data = @{ title = 'Water'; description = ''; icon = 0; color = 4282874344; period_tag = 0; freq_type = 1; freq_value = 1; target_count = 8; unit = 'cup'; remind_time = $null; start_date = 20261125; archived = 0; sort = 0; created = 1000L } },
            @{ table = 'habits'; uuid = $h2Uuid; updated_at = 1000L; deleted = 0; data = @{ title = 'Steps'; description = ''; icon = 0; color = 4282874344; period_tag = 0; freq_type = 1; freq_value = 1; target_count = 8; unit = 'k'; remind_time = $null; start_date = 20261125; archived = 0; sort = 1; created = 1000L } },
            @{ table = 'habit_logs'; uuid = $l1Uuid; updated_at = $tBase; deleted = 0; data = @{ habit_uuid = $h1Uuid; log_date = 20261125; count = 3; memo = 'a'; created = $tBase } },
            @{ table = 'habit_logs'; uuid = $l2Uuid; updated_at = $tBase; deleted = 0; data = @{ habit_uuid = $h2Uuid; log_date = 20261125; count = 5; memo = 'a'; created = $tBase } }
        )

        # Device B pushes within 200ms (< 1000ms): H1 goes 3 -> 5, H2 tries 5 -> 2 (must keep MAX=5!)
        $null = Push-Changes -Token $b.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'habit_logs'; uuid = $l1Uuid; updated_at = ($tBase + 200); deleted = 0; data = @{ habit_uuid = $h1Uuid; log_date = 20261125; count = 5; memo = 'b'; created = $tBase } },
            @{ table = 'habit_logs'; uuid = $l2bUuid; updated_at = ($tBase + 200); deleted = 0; data = @{ habit_uuid = $h2Uuid; log_date = 20261125; count = 2; memo = 'b'; created = $tBase } }
        )

        $pulled = Pull-All -Token $a.access_token -SinceSeq 0 -Limit 500
        $resurrected = $pulled.Changes | Where-Object { $_.uuid -eq $ideaUuid } | Select-Object -First 1
        Assert-True ($null -ne $resurrected) 'resurrected idea present'
        Assert-Equal 0L ([long]$resurrected.deleted) 'resurrected idea deleted=0'
        Assert-Equal 'resurrected' $resurrected.data.content 'resurrected idea content'

        $h1Logs = @($pulled.Changes | Where-Object { $_.table -eq 'habit_logs' -and $_.data.habit_uuid -eq $h1Uuid })
        $h2Logs = @($pulled.Changes | Where-Object { $_.table -eq 'habit_logs' -and $_.data.habit_uuid -eq $h2Uuid })
        Assert-True ($h1Logs.Count -ge 1) 'h1 log present'
        Assert-True ($h2Logs.Count -ge 1) 'h2 log present'
        $h1Latest = $h1Logs | Sort-Object server_seq -Descending | Select-Object -First 1
        $h2Latest = $h2Logs | Sort-Object server_seq -Descending | Select-Object -First 1
        Assert-Equal 5 ([int]$h1Latest.data.count) 'H1 same-second MAX(3,5)=5'
        Assert-Equal 5 ([int]$h2Latest.data.count) 'H2 same-second MAX(5,2)=5'
    }

    Invoke-TestCase -Id 'T2-7.3' -Title 'Deleted List + Note Survival and UNFILED_LIST_UUID Contract' -Action {
        $email = New-RunEmail 't2_7_3'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $b = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop'

        $listUuid = [Guid]::NewGuid().ToString()
        $noteUuid = [Guid]::NewGuid().ToString()
        $unfiledNoteUuid = [Guid]::NewGuid().ToString()

        $null = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'lists'; uuid = $listUuid; updated_at = 2000L; deleted = 0; data = @{ name = 'TempList'; color = 4282874344; icon = 0; grp = ''; sort = 0; pin = 0; default_kind = 2 } },
            @{ table = 'notes'; uuid = $noteUuid; updated_at = 2000L; deleted = 0; data = @{ list_uuid = $listUuid; title = 'Orphan Check'; body = 'keep me'; body_format = 'markdown'; pin = 0; url = $null; created = 2000L; updated = 2000L } }
        )

        $null = Push-Changes -Token $b.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'lists'; uuid = $listUuid; updated_at = 3000L; deleted = 3000L; data = @{ name = 'TempList'; color = 4282874344; icon = 0; grp = ''; sort = 0; pin = 0; default_kind = 2 } },
            @{ table = 'notes'; uuid = $unfiledNoteUuid; updated_at = 3000L; deleted = 0; data = @{ list_uuid = $UnfiledListUuid; title = 'Unfiled'; body = 'fallback'; body_format = 'plain'; pin = 0; url = $null; created = 3000L; updated = 3000L } }
        )

        $pulled = Pull-All -Token $a.access_token -SinceSeq 0 -Limit 500
        $pList = $pulled.Changes | Where-Object { $_.uuid -eq $listUuid } | Select-Object -First 1
        $pNote = $pulled.Changes | Where-Object { $_.uuid -eq $noteUuid } | Select-Object -First 1
        $pUnfiled = $pulled.Changes | Where-Object { $_.uuid -eq $unfiledNoteUuid } | Select-Object -First 1
        Assert-True ($null -ne $pList) 'list present'
        Assert-True ($null -ne $pNote) 'note present'
        Assert-True ($null -ne $pUnfiled) 'unfiled note present'

        Assert-Equal 3000L ([long]$pList.deleted) 'list soft-deleted'
        Assert-Equal 0L ([long]$pNote.deleted) 'note survives list delete'
        $noteListUuid = $pNote.data.list_uuid
        Assert-True ($noteListUuid -eq $UnfiledListUuid -or $noteListUuid -eq $listUuid) "unexpected note.list_uuid: $noteListUuid"
        Assert-Equal $UnfiledListUuid $pUnfiled.data.list_uuid 'UNFILED_LIST_UUID note preserved'
    }

    Invoke-TestCase -Id 'T2-7.4' -Title 'Media Tamper/Digest Mismatch and Missing Blob Rejection' -Action {
        $email = New-RunEmail 't2_7_4'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'

        $expectedBytes = [System.Text.Encoding]::UTF8.GetBytes("expected-$([Guid]::NewGuid().ToString('N'))")
        $tamperedBytes = [System.Text.Encoding]::UTF8.GetBytes("tampered-$([Guid]::NewGuid().ToString('N'))")
        $sha = Get-Sha256Hex -Bytes $expectedBytes

        $badPut = Invoke-ApiBinaryPut -Path "/api/v1/media/$sha" -Bytes $tamperedBytes -Token $a.access_token
        Assert-True ($badPut.Status -eq 400 -or $badPut.Status -eq 422) "expected 400/422 on digest mismatch, got $($badPut.Status)"

        $getAfterBad = Invoke-ApiBinaryGet -Path "/api/v1/media/$sha" -Token $a.access_token
        Assert-Equal 404 $getAfterBad.Status 'tampered blob must not be stored (expected 404)'

        $invalidHashPut = Invoke-ApiBinaryPut -Path '/api/v1/media/not-a-valid-sha256' -Bytes $tamperedBytes -Token $a.access_token
        Assert-True ($invalidHashPut.Status -eq 400 -or $invalidHashPut.Status -eq 404 -or $invalidHashPut.Status -eq 422) "expected 400/404/422 on invalid hash, got $($invalidHashPut.Status)"

        $missingSha = '0' * 64
        $missingGet = Invoke-ApiBinaryGet -Path "/api/v1/media/$missingSha" -Token $a.access_token
        Assert-Equal 404 $missingGet.Status 'missing blob expected 404'
    }

    Invoke-TestCase -Id 'T2-7.5' -Title 'Multi-Tenant Isolation and Unauthenticated Rejection' -Action {
        $unauth = Invoke-ApiJson -Method 'GET' -Path '/api/v1/sync/pull?since_seq=0&limit=10'
        Assert-Equal 401 $unauth.Status 'unauthenticated pull expected 401'

        $emailA = New-RunEmail 't2_7_5_a'
        $emailB = New-RunEmail 't2_7_5_b'
        $pw = 'YiqiPass!2026'
        $accA = Register-Account -Email $emailA -Password $pw -DeviceId 'shared-dev-id' -DeviceName 'Device A'
        $accB = Register-Account -Email $emailB -Password $pw -DeviceId 'other-dev-id' -DeviceName 'Device B'

        $secretIdea = [Guid]::NewGuid().ToString()
        $null = Push-Changes -Token $accA.access_token -DeviceId 'shared-dev-id' -Changes @(
            @{ table = 'ideas'; uuid = $secretIdea; updated_at = 1764000300000L; deleted = 0; data = @{ content = 'Account A secret'; created = 1764000300000L } }
        )

        $pullB = Pull-All -Token $accB.access_token -SinceSeq 0 -Limit 500
        $bUuids = @($pullB.Changes | ForEach-Object { $_.uuid })
        Assert-True (-not ($bUuids -contains $secretIdea)) 'Account B must not pull Account A rows'

        # Account B attempting to delete Account A's device_id must not affect Account A
        $null = Invoke-ApiJson -Method 'DELETE' -Path '/api/v1/auth/devices/shared-dev-id' -Token $accB.access_token
        $pullA = Pull-All -Token $accA.access_token -SinceSeq 0 -Limit 500
        $aUuids = @($pullA.Changes | ForEach-Object { $_.uuid })
        Assert-True ($aUuids -contains $secretIdea) 'Account A device remains active and retains its rows'
    }
}

if ($runTier3) {
    Invoke-TestCase -Id 'T3-HTTP-01' -Title 'Cross-Device Idea + Audio Attachment -> Note & Habit Conversion Sync' -Action {
        Assert-True (Test-Path $SampleWavPath) "missing fixture $SampleWavPath"
        $email = New-RunEmail 't3_http_01'
        $pw = 'YiqiPass!2026'
        $a = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Android'
        $b = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Desktop'

        $wavBytes = [System.IO.File]::ReadAllBytes($SampleWavPath)
        $wavSha = Get-Sha256Hex -Bytes $wavBytes
        $ex = Invoke-ApiJson -Method 'POST' -Path '/api/v1/media/exists' -Token $a.access_token -Body @{ sha256s = @($wavSha) }
        Assert-Equal 200 $ex.Status 'media/exists failed'
        if (@(Get-JsonArray -Object $ex.Json -Name 'missing') -contains $wavSha) {
            $put = Invoke-ApiBinaryPut -Path "/api/v1/media/$wavSha" -Bytes $wavBytes -Token $a.access_token
            Assert-Equal 200 $put.Status 'media PUT failed'
        }

        $t1 = 1764000400000L
        $idea1 = [Guid]::NewGuid().ToString()
        $att1 = [Guid]::NewGuid().ToString()
        $idea2 = [Guid]::NewGuid().ToString()
        $push1 = Push-Changes -Token $a.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'ideas'; uuid = $idea1; updated_at = $t1; deleted = 0; data = @{ content = 'Voice note to archive'; created = $t1 } },
            @{ table = 'attachments'; uuid = $att1; updated_at = $t1; deleted = 0; data = @{ note_uuid = $null; idea_uuid = $idea1; path = 'sample-16k-mono.wav'; mime = 'audio/wav'; size = $wavBytes.Length; duration = 500; sort = 0; sha256 = $wavSha } },
            @{ table = 'ideas'; uuid = $idea2; updated_at = $t1; deleted = 0; data = @{ content = 'Gym 3x weekly'; created = $t1 } }
        )
        Assert-Equal 3 @(Get-JsonArray -Object $push1 -Name 'accepted').Count 'push1 accepted'

        $pullB = Pull-All -Token $b.access_token -SinceSeq 0 -Limit 500
        $dl = Invoke-ApiBinaryGet -Path "/api/v1/media/$wavSha" -Token $b.access_token
        Assert-Equal 200 $dl.Status 'desktop media GET failed'
        Assert-Equal $wavSha (Get-Sha256Hex -Bytes $dl.Bytes) 'desktop verified wav sha256'

        # Desktop converts idea1 -> Note (reassigning att1) and idea2 -> WEEKLY_QUOTA Habit
        $t2 = $t1 + 5000
        $listUuid = [Guid]::NewGuid().ToString()
        $noteUuid = [Guid]::NewGuid().ToString()
        $habitUuid = [Guid]::NewGuid().ToString()
        $push2 = Push-Changes -Token $b.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'lists'; uuid = $listUuid; updated_at = $t2; deleted = 0; data = @{ name = 'Archive'; color = 4282874344; icon = 1; grp = ''; sort = 0; pin = 0; default_kind = 2 } },
            @{ table = 'notes'; uuid = $noteUuid; updated_at = $t2; deleted = 0; data = @{ list_uuid = $listUuid; title = 'Voice Archive'; body = 'Audio attached'; body_format = 'markdown'; pin = 0; url = $null; created = $t2; updated = $t2 } },
            @{ table = 'attachments'; uuid = $att1; updated_at = $t2; deleted = 0; data = @{ note_uuid = $noteUuid; idea_uuid = $null; path = 'sample-16k-mono.wav'; mime = 'audio/wav'; size = $wavBytes.Length; duration = 500; sort = 0; sha256 = $wavSha } },
            @{ table = 'ideas'; uuid = $idea1; updated_at = $t2; deleted = $t2; data = @{ content = 'Voice note to archive'; created = $t1 } },
            @{ table = 'habits'; uuid = $habitUuid; updated_at = $t2; deleted = 0; data = @{ title = 'Gym 3x weekly'; description = ''; icon = 2; color = 4282874344; period_tag = 3; freq_type = 3; freq_value = 3; target_count = 1; unit = 'session'; remind_time = $null; start_date = 20261125; archived = 0; sort = 0; created = $t2 } },
            @{ table = 'ideas'; uuid = $idea2; updated_at = $t2; deleted = $t2; data = @{ content = 'Gym 3x weekly'; created = $t1 } }
        )
        Assert-Equal 6 @(Get-JsonArray -Object $push2 -Name 'accepted').Count 'push2 accepted'

        $pullA = Pull-All -Token $a.access_token -SinceSeq ([long]$push1.latest_seq) -Limit 500
        $pAtt = $pullA.Changes | Where-Object { $_.uuid -eq $att1 } | Select-Object -First 1
        $pHabit = $pullA.Changes | Where-Object { $_.uuid -eq $habitUuid } | Select-Object -First 1
        $pIdea1 = $pullA.Changes | Where-Object { $_.uuid -eq $idea1 } | Select-Object -First 1
        Assert-True ($null -ne $pAtt) 'attachment pulled'
        Assert-True ($null -ne $pHabit) 'habit pulled'
        Assert-True ($null -ne $pIdea1) 'idea1 tombstone pulled'
        Assert-Equal $noteUuid $pAtt.data.note_uuid 'attachment reassigned to note_uuid'
        Assert-True ($null -eq (Get-Prop $pAtt.data 'idea_uuid')) 'attachment idea_uuid cleared'
        Assert-Equal 3 ([int]$pHabit.data.freq_type) 'habit freq_type=WEEKLY_QUOTA'
        Assert-True ([long]$pIdea1.deleted -gt 0) 'idea1 tombstoned'
    }
}

if ($runTier4) {
    Invoke-TestCase -Id 'T4-HTTP-01' -Title 'Full v1.0 Dual-Device Offline Edit, Conflict & Media Journey' -Action {
        Assert-True (Test-Path $SampleWavPath) "missing fixture $SampleWavPath"
        $email = New-RunEmail 't4_http_01'
        $pw = 'YiqiPass!2026'
        $android = Register-Account -Email $email -Password $pw -DeviceId 'android-dev' -DeviceName 'Pixel 9'
        $desktop = Login-Account -Email $email -Password $pw -DeviceId 'desktop-dev' -DeviceName 'Windows 11 Desktop'

        $t0 = 1764001000000L
        $listUuid = [Guid]::NewGuid().ToString()
        $ideaUuid = [Guid]::NewGuid().ToString()
        $taskUuid = [Guid]::NewGuid().ToString()
        $subUuid = [Guid]::NewGuid().ToString()
        $remUuid = [Guid]::NewGuid().ToString()
        $habitUuid = [Guid]::NewGuid().ToString()
        $noteUuid = [Guid]::NewGuid().ToString()
        $attUuid = [Guid]::NewGuid().ToString()

        $wavBytes = [System.IO.File]::ReadAllBytes($SampleWavPath)
        $wavSha = Get-Sha256Hex -Bytes $wavBytes
        $ex0 = Invoke-ApiJson -Method 'POST' -Path '/api/v1/media/exists' -Token $android.access_token -Body @{ sha256s = @($wavSha) }
        Assert-Equal 200 $ex0.Status 'initial media exists'
        if (@(Get-JsonArray -Object $ex0.Json -Name 'missing') -contains $wavSha) {
            $put0 = Invoke-ApiBinaryPut -Path "/api/v1/media/$wavSha" -Bytes $wavBytes -Token $android.access_token
            Assert-Equal 200 $put0.Status 'initial media PUT'
        }

        $seedPush = Push-Changes -Token $android.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'lists'; uuid = $listUuid; updated_at = $t0; deleted = 0; data = @{ name = 'Inbox'; color = 4282874344; icon = 0; grp = ''; sort = 0; pin = 0; default_kind = 2 } },
            @{ table = 'ideas'; uuid = $ideaUuid; updated_at = $t0; deleted = 0; data = @{ content = 'Initial idea'; created = $t0 } },
            @{ table = 'tasks'; uuid = $taskUuid; updated_at = $t0; deleted = 0; data = @{ title = 'Initial task'; note = 'v1'; due = ($t0 + 86400000); end = $null; priority = 2; done = 0; completed = $null; created = $t0 } },
            @{ table = 'subs'; uuid = $subUuid; updated_at = $t0; deleted = 0; data = @{ task_uuid = $taskUuid; title = 'Sub 1'; done = 0; sort = 0 } },
            @{ table = 'reminders'; uuid = $remUuid; updated_at = $t0; deleted = 0; data = @{ task_uuid = $taskUuid; minutes = 10; snooze = $null } },
            @{ table = 'habits'; uuid = $habitUuid; updated_at = $t0; deleted = 0; data = @{ title = 'Water'; description = ''; icon = 1; color = 4282874344; period_tag = 1; freq_type = 1; freq_value = 1; target_count = 8; unit = 'cup'; remind_time = 600; start_date = 20261125; archived = 0; sort = 0; created = $t0 } },
            @{ table = 'notes'; uuid = $noteUuid; updated_at = $t0; deleted = 0; data = @{ list_uuid = $listUuid; title = 'Audio Note'; body = 'Listen'; body_format = 'markdown'; pin = 1; url = $null; created = $t0; updated = $t0 } },
            @{ table = 'attachments'; uuid = $attUuid; updated_at = $t0; deleted = 0; data = @{ note_uuid = $noteUuid; idea_uuid = $null; path = 'sample-16k-mono.wav'; mime = 'audio/wav'; size = $wavBytes.Length; duration = 500; sort = 0; sha256 = $wavSha } }
        )
        Assert-Equal 8 @(Get-JsonArray -Object $seedPush -Name 'accepted').Count 'seedPush accepted 8'

        $dPull1 = Pull-All -Token $desktop.access_token -SinceSeq 0 -Limit 500
        Assert-True ($dPull1.Changes.Count -ge 8) 'desktop received initial 8 rows'

        # Concurrent offline edits:
        # - Desktop deletes task at t0+2000, checks in habit count=5 at t0+2100
        # - Android edits task later at t0+3000 (resurrects!), checks in habit count=3 at t0+2000 (same second -> MAX=5), updates note + adds new media
        $tDel = $t0 + 2000
        $tHabD = $t0 + 2100
        $tRes = $t0 + 3000
        $tHabA = $t0 + 2000
        $logAUuid = [Guid]::NewGuid().ToString()
        $logDUuid = [Guid]::NewGuid().ToString()

        $null = Push-Changes -Token $desktop.access_token -DeviceId 'desktop-dev' -Changes @(
            @{ table = 'tasks'; uuid = $taskUuid; updated_at = $tDel; deleted = $tDel; data = @{ title = 'Initial task'; note = 'v1'; due = ($t0 + 86400000); end = $null; priority = 2; done = 0; completed = $null; created = $t0 } },
            @{ table = 'habit_logs'; uuid = $logDUuid; updated_at = $tHabD; deleted = 0; data = @{ habit_uuid = $habitUuid; log_date = 20261125; count = 5; memo = 'desktop'; created = $tHabD } }
        )

        $newBlob = [System.Text.Encoding]::UTF8.GetBytes("journey-attachment-$([Guid]::NewGuid().ToString('N'))")
        $newSha = Get-Sha256Hex -Bytes $newBlob
        $putNew = Invoke-ApiBinaryPut -Path "/api/v1/media/$newSha" -Bytes $newBlob -Token $android.access_token
        Assert-Equal 200 $putNew.Status 'android new media PUT'
        $newAttUuid = [Guid]::NewGuid().ToString()

        $null = Push-Changes -Token $android.access_token -DeviceId 'android-dev' -Changes @(
            @{ table = 'tasks'; uuid = $taskUuid; updated_at = $tRes; deleted = 0; data = @{ title = 'Resurrected task'; note = 'v2'; due = ($t0 + 86400000); end = $null; priority = 3; done = 0; completed = $null; created = $t0 } },
            @{ table = 'habit_logs'; uuid = $logAUuid; updated_at = $tHabA; deleted = 0; data = @{ habit_uuid = $habitUuid; log_date = 20261125; count = 3; memo = 'android'; created = $tHabA } },
            @{ table = 'notes'; uuid = $noteUuid; updated_at = $tRes; deleted = 0; data = @{ list_uuid = $listUuid; title = 'Audio Note v2'; body = 'Updated'; body_format = 'markdown'; pin = 1; url = $null; created = $t0; updated = $tRes } },
            @{ table = 'attachments'; uuid = $newAttUuid; updated_at = $tRes; deleted = 0; data = @{ note_uuid = $noteUuid; idea_uuid = $null; path = 'extra.txt'; mime = 'text/plain'; size = $newBlob.Length; duration = 0; sort = 1; sha256 = $newSha } }
        )

        $finalPullD = Pull-All -Token $desktop.access_token -SinceSeq 0 -Limit 500
        $finalTask = $finalPullD.Changes | Where-Object { $_.uuid -eq $taskUuid } | Sort-Object server_seq -Descending | Select-Object -First 1
        $finalNote = $finalPullD.Changes | Where-Object { $_.uuid -eq $noteUuid } | Sort-Object server_seq -Descending | Select-Object -First 1
        $finalHabLog = $finalPullD.Changes | Where-Object { $_.table -eq 'habit_logs' -and $_.data.habit_uuid -eq $habitUuid } | Sort-Object server_seq -Descending | Select-Object -First 1
        Assert-True ($null -ne $finalTask) 'finalTask present'
        Assert-True ($null -ne $finalNote) 'finalNote present'
        Assert-True ($null -ne $finalHabLog) 'finalHabLog present'

        Assert-Equal 0L ([long]$finalTask.deleted) 'task resurrected on final pull'
        Assert-Equal 'Resurrected task' $finalTask.data.title 'resurrected task title'
        Assert-Equal 'Audio Note v2' $finalNote.data.title 'updated note title'
        Assert-Equal 5 ([int]$finalHabLog.data.count) 'habit_log count converged to MAX=5'

        $dlNew = Invoke-ApiBinaryGet -Path "/api/v1/media/$newSha" -Token $desktop.access_token
        Assert-Equal 200 $dlNew.Status 'desktop downloaded new attachment'
        Assert-Equal $newSha (Get-Sha256Hex -Bytes $dlNew.Bytes) 'new attachment sha256 verified'

        $devs = Invoke-ApiJson -Method 'GET' -Path '/api/v1/auth/devices' -Token $android.access_token
        Assert-Equal 200 $devs.Status 'devices check'
        Assert-Equal 2 @(Get-JsonArray -Object $devs.Json -Name 'devices').Count 'both devices active'
    }
}

Write-Host ''
Write-Host "Server E2E Summary: Passed=$($script:Passed), Failed=$($script:Failed)"
if ($script:Failed -gt 0) {
    foreach ($f in $script:Failures) {
        Write-Host "  FAILURE: $f"
    }
    exit 1
}
exit 0
