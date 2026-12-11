param(
    [string]$Passcode = '',
    [string]$AllowedOrigin = '',
    [string]$AwsProfile = 'dataservice',
    [string]$Region = 'eu-north-1',
    [string]$Stack = 'dataservice',
    [string]$Maven = 'mvn',
    [string]$MavenRepo = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$aws = @('--profile', $AwsProfile, '--region', $Region)
$mavenArgs = @('-q', '-B')
if ($MavenRepo) { $mavenArgs += "-Dmaven.repo.local=$MavenRepo" }

function Assert-Success {
    if ($LASTEXITCODE -ne 0) { throw "Command failed with exit code $LASTEXITCODE" }
}

function Get-BucketName {
    aws cloudformation describe-stacks --stack-name $Stack --query "Stacks[0].Outputs[?OutputKey=='BucketName'].OutputValue" --output text @aws
}

function Publish-Stack([string[]]$Overrides) {
    $arguments = @('--template-file', "$PSScriptRoot/template.yaml", '--stack-name', $Stack,
        '--capabilities', 'CAPABILITY_IAM', '--no-fail-on-empty-changeset')
    if ($Overrides) { $arguments += '--parameter-overrides'; $arguments += $Overrides }
    aws cloudformation deploy @arguments @aws
    Assert-Success
}

foreach ($module in 'spark-jobs', 'backend') {
    & $Maven @mavenArgs -f "$root/$module/pom.xml" package
    Assert-Success
}

try { $bucket = Get-BucketName } catch { $bucket = $null }
if (-not $bucket) {
    # First run: the bucket must exist before the backend code can be uploaded.
    Publish-Stack
    $bucket = Get-BucketName
    Assert-Success
}

$backendJar = "$root/backend/target/backend.jar"
$codeKey = "code/backend-$((Get-FileHash $backendJar).Hash.Substring(0, 16)).jar"

aws s3 cp "$root/spark-jobs/target/spark-jobs.jar" "s3://$bucket/scripts/spark-jobs.jar" @aws
Assert-Success
aws s3 cp "$PSScriptRoot/entry.scala" "s3://$bucket/scripts/entry.scala" @aws
Assert-Success
aws s3 cp $backendJar "s3://$bucket/$codeKey" @aws
Assert-Success

$overrides = @("ApiCodeKey=$codeKey")
if ($Passcode) { $overrides += "Passcode=$Passcode" }
if ($AllowedOrigin) { $overrides += "AllowedOrigin=$AllowedOrigin" }
Publish-Stack $overrides

aws cloudformation describe-stacks --stack-name $Stack --query "Stacks[0].Outputs" --output table @aws
