md $Env:SIGN_KEY_LOCATION -force
cd $Env:SIGN_KEY_LOCATION

echo "Stopping gpg-agent and removing GNUPG folder"
Stop-Process -Name "gpg-agent" -ErrorAction SilentlyContinue
rm -r -fo C:\Users\builduser\.gnupg 2>null

# Hard-coding path for GPG since this fails on TeamCity
# $gpg=(get-command gpg.exe).Path
$gpgDirectory="C:\Program Files\Git\usr\bin"
$gpg="$gpgDirectory\gpg.exe"
Set-Alias -Name gpg2.exe -Value $gpg

# The Gradle step and the end of this script call the GnuPG programs by name.
# The keybox daemon of GnuPG also needs the directory on the PATH, or the import fails.
if (-not (Get-Command gpg.exe -ErrorAction SilentlyContinue)) {
    echo "Adding $gpgDirectory to the end of the PATH"
    $Env:PATH = "$Env:PATH;$gpgDirectory"
    $escapedPath = $Env:PATH -replace "([|'\[\]])", '|$1'
    Write-Host "##teamcity[setParameter name='env.PATH' value='$escapedPath']"
}

echo "Exporting public key"
[System.IO.File]::WriteAllText("$pwd\keyfile", $Env:SIGN_KEY_PUBLIC)
& $gpg --batch --import keyfile
rm keyfile

echo "Exporting private key"
[System.IO.File]::WriteAllText("$pwd\keyfile", $Env:SIGN_KEY_PRIVATE)
& $gpg --allow-secret-key-import --batch --import keyfile
rm keyfile
& $gpg --list-keys

& $gpg --batch --list-secret-keys $Env:SIGN_KEY_ID | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Error "GnuPG has no private key $Env:SIGN_KEY_ID after the import, so the build can't sign the artifacts."
    exit 1
}

echo "Sending keys"
& $gpg --keyserver hkps://keyserver.ubuntu.com --send-keys $Env:SIGN_KEY_ID

& "gpgconf" --kill gpg-agent
& "gpgconf" --homedir "/c/Users/builduser/.gnupg" --launch gpg-agent
