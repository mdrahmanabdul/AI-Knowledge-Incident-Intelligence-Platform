# Day 18: evaluates search (and optionally answers) against the golden set.
# Needs: the compose stack, query-service on 8081, the sample corpus uploaded (samples\upload-corpus.ps1).
#   powershell -ExecutionPolicy Bypass -File samples\run-evaluation.ps1            # retrieval only (fast)
#   powershell -ExecutionPolicy Bypass -File samples\run-evaluation.ps1 -Answers   # + answers (calls qwen3:4b, slow)
param([switch]$Answers, [double]$MinRecall = 0.8)

$jar = "evaluation\retrieval-eval\target\retrieval-eval-0.1.0-SNAPSHOT.jar"
if (-not (Test-Path $jar)) {
    mvn -q -pl evaluation/retrieval-eval -am package -DskipTests
}
$runArgs = @("-jar", $jar, "--golden", "evaluation\golden-sets\golden-v1.json", "--out", "evaluation\reports", "--min-recall", $MinRecall)
if ($Answers) { $runArgs += "--answers" }
java @runArgs
exit $LASTEXITCODE
