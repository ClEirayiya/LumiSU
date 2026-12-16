param(
    [Parameter(Mandatory = $true)][string]$RepositoryRoot,
    [Parameter(Mandatory = $true)][string]$CompilerClasspath,
    [Parameter(Mandatory = $true)][string]$DependenciesClasspath,
    [string]$Java = 'java',
    [string]$OutputDirectory = (Join-Path $env:TEMP ('claudsu-script-ai-' + [guid]::NewGuid().ToString('N')))
)
$ErrorActionPreference = 'Stop'
$sourceRoot = Join-Path $RepositoryRoot 'manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai'
$sourceNames = @('ScriptAiConfig.kt', 'ScriptAiJson.kt', 'ScriptAiCipher.kt', 'ScriptAiVault.kt', 'ScriptAiClient.kt', 'ScriptAiPayload.kt')
$sources = @($sourceNames | ForEach-Object { Join-Path $sourceRoot $_ })
$sources += Join-Path $RepositoryRoot 'manager/app/src/test/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiSafetyTest.kt'
foreach ($source in $sources) {
    if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw 'AI source file is missing' }
}
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$outputJar = Join-Path $OutputDirectory 'script-ai-checks.jar'
& $Java -cp $CompilerClasspath org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath $DependenciesClasspath -d $outputJar @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
# Android API stubs are compile-only. Runtime tests use the actual JVM OkHttp and crypto paths.
$runtimeClasspath = ($DependenciesClasspath.Split(';') | Where-Object { [System.IO.Path]::GetFileName($_) -ne 'android.jar' }) -join ';'
& $Java -cp ($outputJar + ';' + $runtimeClasspath) org.junit.runner.JUnitCore me.weishu.claudsu.data.scriptreview.ai.ScriptAiSafetyTest
exit $LASTEXITCODE
