param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [ValidateRange(2,15)][int]$SecondsPerRate=5,
    [int[]]$Rates=@(100,125,250,500,1000,0),
    [ValidatePattern('^dev\.uwumouse\.app(?:\.[a-z][a-z0-9_]*)?$')]
    [string]$ApplicationId='dev.uwumouse.app.nativepreview',
    [string]$Destination,
    [switch]$MeasureLatency
)
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
. "$PSScriptRoot\AndroidTools.ps1"
$adbPath=Get-ProjectAdb
$targetSerial=Get-ProjectDevice $adbPath $Serial
if(!$Rates.Count -or @($Rates|Where-Object { $_ -lt 0 -or $_ -gt 1000 }).Count) { throw 'Rates must be between 0 and 1000 Hz' }
function Read-MapperResult([string]$Method,[string[]]$Extra=@()) {
    $wire=((& $adbPath -s $targetSerial shell content call --uri "content://$ApplicationId.backend" --method $Method @Extra)-join '')
    if($LASTEXITCODE -ne 0 -or $wire -notmatch '^Result: Bundle\[\{json=(.*)\}\]$') { throw "Mapper diagnostics unavailable: $Method" }
    $Matches[1]|ConvertFrom-Json
}
function Set-NativeRate([int]$Rate) {
    $wire=((& $adbPath -s $targetSerial shell content call --uri "content://$ApplicationId.backend" --method nativeCaptureRate --arg $Rate)-join '')
    if($LASTEXITCODE -ne 0 -or $wire -notmatch '^Result: Bundle\[\{' -or $wire -notmatch 'accepted=true') { throw "Native rate was rejected: $wire" }
}
function Wait-NativeRate([long]$CaptureId,[int]$Rate) {
    $deadline=[Diagnostics.Stopwatch]::StartNew()
    do {
        $status=Read-MapperResult 'diagnostics'
        if(!$status.nativeCapture.running -or [long]$status.nativeCapture.captureId -ne $CaptureId) { throw 'Native capture changed while setting the rate.' }
        if([int]$status.nativeCapture.mouseRateHz -eq $Rate) { return $status }
        Start-Sleep -Milliseconds 50
    } while($deadline.ElapsedMilliseconds -lt 2000)
    throw 'Native rate has not applied.'
}
function Get-MoveAckLatency($Start,$Stop) {
    $values=[System.Collections.Generic.List[double]]::new()
    $page=$Stop
    $submit=$null
    $read=0
    $unpaired=0
    while($true) {
        if($page.runId -ne $Start.runId -or $page.pid -ne $Start.pid -or $page.enabled -or $page.recordsOffset -ne $read) {
            throw 'Probe identity or pagination changed during export.'
        }
        foreach($record in $page.records) {
            $read++
            switch($record.stage) {
                'injectionSubmit_syntheticComposition' {
                    if($null -ne $submit) { $unpaired++ }
                    $submit=$record
                }
                'injectionAck_syntheticComposition' {
                    if($null -eq $submit -or $submit.action -ne $record.action -or $submit.eventTimeMs -ne $record.eventTimeMs -or
                       $record.observedTimeNanos -lt $submit.observedTimeNanos) {
                        $unpaired++
                    } elseif(([int]$record.action -band 255) -eq 2) {
                        $values.Add(([long]$record.observedTimeNanos-[long]$submit.observedTimeNanos)/1e6)
                    }
                    $submit=$null
                }
                'touchTransitionSubmit_syntheticComposition' {
                    if($null -ne $submit) { $unpaired++; $submit=$null }
                }
            }
        }
        if($null -eq $page.nextRecordsOffset) { break }
        $page=Read-MapperResult 'latencySnapshot' @('--extra',"offset:i:$([int]$page.nextRecordsOffset)",'--extra','limit:i:512')
    }
    if($read -ne $Stop.storedCount) { throw 'Incomplete probe export.' }
    if($null -ne $submit) { $unpaired++ }
    $values.Sort()
    $result=[ordered]@{samples=$values.Count;p50Ms=$null;p95Ms=$null;p99Ms=$null;maxMs=$null;
        overwrittenRecords=$Stop.overwrittenCount;unpairedRecords=$unpaired}
    if($values.Count) {
        $last=$values.Count-1
        $result.p50Ms=$values[[int][Math]::Floor($last*.50)]
        $result.p95Ms=$values[[int][Math]::Floor($last*.95)]
        $result.p99Ms=$values[[int][Math]::Floor($last*.99)]
        $result.maxMs=$values[$last]
    }
    return $result
}
$initial=Read-MapperResult 'diagnostics'
if(!$initial.nativeCapture.running -or !$initial.nativeCapture.captureMouse) { throw 'Start native mouse capture before measuring' }
if($initial.nativeCapture.PSObject.Properties.Name -notcontains 'mouseRateHz') { throw 'Install a backend with native rate support' }
if($MeasureLatency) {
    if(!$initial.active -or $initial.pointerMode -ne 'camera' -or $initial.releaseUnverified) { throw 'Start an active camera mapping before measuring latency.' }
    if((Read-MapperResult 'latencySnapshot' @('--extra','limit:i:0')).enabled) { throw 'A latency capture is already in progress.' }
}
$captureId=[long]$initial.nativeCapture.captureId
$originalRate=[int]$initial.nativeCapture.mouseRateHz
$rows=@()
$restored=$false
$restoreError=$null
try {
    foreach($rate in $Rates) {
        Set-NativeRate $rate
        $before=Wait-NativeRate $captureId $rate
        Write-Host "Rate $rate Hz ($SecondsPerRate s). Keep moving the mouse using the same workload."
        $latency=$null
        if($MeasureLatency) {
            if(!$before.active -or $before.pointerMode -ne 'camera' -or $before.releaseUnverified) { throw 'Camera mapping changed before the latency window.' }
            # Keep a bounded tail after the rate settles. Five probe records per
            # delivered move can fill the ring quickly at higher capture rates.
            Start-Sleep -Seconds ($SecondsPerRate-1)
            $probe=Read-MapperResult 'latencyStart' @('--extra','durationMs:i:750')
            try { Start-Sleep -Milliseconds 750 }
            finally { $stopped=Read-MapperResult 'latencyStop' }
        } else { Start-Sleep -Seconds $SecondsPerRate }
        $after=Read-MapperResult 'diagnostics'
        if(!$after.nativeCapture.running -or [long]$after.nativeCapture.captureId -ne $captureId -or [int]$after.nativeCapture.mouseRateHz -ne $rate) { throw 'Capture changed during measurement' }
        if($MeasureLatency) {
            if(!$after.active -or $after.pointerMode -ne 'camera' -or $after.releaseUnverified -or
               $after.metricsSessionId -ne $before.metricsSessionId -or $after.backendTimingSessionId -ne $before.backendTimingSessionId -or
               $after.workerGeneration -ne $before.workerGeneration) {
                throw 'Camera mapping changed during the latency window.'
            }
            $latency=Get-MoveAckLatency $probe $stopped
        }
        $seconds=([long]$after.uptimeMs-[long]$before.uptimeMs)/1000.0
        if($seconds -le 0) { throw 'Invalid measurement interval' }
        $raw=[long]$after.nativeCapture.rawMotionSamples-[long]$before.nativeCapture.rawMotionSamples
        $batches=[long]$after.nativeCapture.mouseBatches-[long]$before.nativeCapture.mouseBatches
        $delivered=[long]$after.nativeCapture.deliveredMotionSamples-[long]$before.nativeCapture.deliveredMotionSamples
        $barriers=[long]$after.nativeCapture.barrierFlushes-[long]$before.nativeCapture.barrierFlushes
        $injected=[long]$after.injected-[long]$before.injected
        $rows+=[pscustomobject]@{
            rateHz=$rate;seconds=$seconds;rawSamples=$raw;deliveredSamples=$delivered;deliveries=$batches
            rawSamplesPerSecond=[Math]::Round($raw/$seconds,2)
            deliveriesPerSecond=[Math]::Round($batches/$seconds,2)
            injectedFrames=$injected;injectedFramesPerSecond=[Math]::Round($injected/$seconds,2)
            discardedSamples=[long]$after.nativeCapture.discardedMotionSamples-[long]$before.nativeCapture.discardedMotionSamples
            moveAckSamples=if($latency) { $latency.samples } else { $null }
            moveAckP99Ms=if($latency) { $latency.p99Ms } else { $null }
            moveAckLatencyMs=$latency
            barrierFlushes=$barriers
            captureId=$captureId;displayId=$after.targetDisplayId
            nativeReadCalls=[long]$after.nativeCapture.nativeReadCalls-[long]$before.nativeCapture.nativeReadCalls
        }
    }
} finally {
    try {
        $current=Read-MapperResult 'diagnostics'
        if($current.nativeCapture.running -and [long]$current.nativeCapture.captureId -eq $captureId) {
            Set-NativeRate $originalRate
            $null=Wait-NativeRate $captureId $originalRate
            $restored=$true
        }
    } catch { $restoreError=$_.Exception.Message }
    $report=[ordered]@{
        scope='Physical movement delivery from native reader; edge flushes can exceed the movement cap. Not USB polling or image latency.'
        latencyScope='Optional 750 ms probe pairs ordinary MOVE submissions and replies near the end of each rate window. A reply can be a rejection. Percentiles use the retained records; check overwrites, unpaired records and sample count.'
        instrumented=[bool]$MeasureLatency
        originalRateHz=$originalRate;originalRateRestored=$restored;restoreError=$restoreError;profilesModified=$false;measurements=$rows
    }
    if($Destination) {
        $path=[IO.Path]::GetFullPath($Destination)
        New-Item -ItemType Directory -Path (Split-Path -Parent $path) -Force|Out-Null
        $report|ConvertTo-Json -Depth 12|Set-Content -LiteralPath $path -Encoding UTF8
    }
}
if($restoreError) { throw "Could not restore the original native capture rate: $restoreError" }
$columns=@('rateHz','rawSamplesPerSecond','deliveriesPerSecond','injectedFramesPerSecond','barrierFlushes','seconds')
if($MeasureLatency) { $columns+=@('moveAckSamples','moveAckP99Ms') }
$rows|Format-Table -Property $columns -AutoSize
