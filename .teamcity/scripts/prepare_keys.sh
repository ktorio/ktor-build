#!/bin/sh
set -eux pipefail

# The steps of the build call gpg by name. Homebrew is not on the PATH of every macOS agent.
# On such an agent, this step installs GnuPG with Homebrew when Homebrew has none.
if ! command -v gpg >/dev/null 2>&1; then
  for homebrew in /opt/homebrew/bin /usr/local/bin; do
    if [ -x "$homebrew/brew" ]; then
      [ -x "$homebrew/gpg" ] || "$homebrew/brew" install gnupg
      PATH="$PATH:$homebrew"
      # Without the trace, the log has the service message only once
      set +x
      echo "##teamcity[setParameter name='env.PATH' value='$(printf '%s' "$PATH" | sed "s/[]|'[]/|&/g")']"
      set -x
      break
    fi
  done
fi

mkdir -p "$SIGN_KEY_LOCATION"
cd "$SIGN_KEY_LOCATION"
rm -rf .gnupg

export HOME=$(pwd)
export GPG_TTY=$(tty)

echo "Exporting public key"
echo "$SIGN_KEY_PUBLIC" > keyfile
gpg --batch --import keyfile
rm -v keyfile

echo "Exporting private key"
echo "$SIGN_KEY_PRIVATE" > keyfile
gpg --allow-secret-key-import --batch --import keyfile
rm -v keyfile

echo "Sending keys"
gpg --keyserver hkps://keyserver.ubuntu.com --send-keys "$SIGN_KEY_ID"
