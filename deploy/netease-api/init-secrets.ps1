# Run as the same Windows user who operates Docker Desktop.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$directory = Join-Path $root '.netease-secrets'
if (!(Test-Path -LiteralPath $directory)) {
    New-Item -ItemType Directory -Path $directory | Out-Null
}
$item = Get-Item -Force -LiteralPath $directory
if (!$item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw 'Expected a private local directory.'
}
$expected = @('bridge.key', 'bridge.crt', 'bridge.token', 'storage.key')
foreach ($entry in (Get-ChildItem -Force -LiteralPath $directory)) {
    if ($entry.Name -notin $expected -or $entry.PSIsContainer -or ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Unexpected entry in the secret directory.'
    }
}
$current = [Security.Principal.WindowsIdentity]::GetCurrent().User
$acl = Get-Acl -LiteralPath $directory
if ($acl.GetOwner([Security.Principal.SecurityIdentifier]).Value -ne $current.Value) {
    throw 'Run this script as the owner of the secret directory.'
}
$acl.SetAccessRuleProtection($true, $false)
foreach ($id in @($current.Value, 'S-1-5-18', 'S-1-5-32-544')) {
    $sid = [Security.Principal.SecurityIdentifier]::new($id)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new(
        $sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')
    $acl.SetAccessRule($rule)
}
Set-Acl -LiteralPath $directory -AclObject $acl
node (Join-Path $PSScriptRoot 'init-secrets.cjs')
if ($LASTEXITCODE -ne 0) { throw 'Secret initialization failed.' }
