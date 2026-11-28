#!/bin/bash
set -euo pipefail

# Installs CocoaPods as a gem and prints its version.
# An agent whose Ruby can't install gems gets a portable Ruby in the temporary directory of the build.

if command -v brew >/dev/null 2>&1; then
  # CocoaPods of Homebrew uses Ruby 4, so the step removes it and installs the gem for the Ruby of the agent
  brew uninstall cocoapods || true
fi

agent_gem_directory_is_writable() {
  command -v ruby >/dev/null 2>&1 && command -v gem >/dev/null 2>&1 && ruby -e 'exit(File.writable?(Gem.dir))'
}

if agent_gem_directory_is_writable && gem install cocoapods --no-document; then
  pod --version
  exit 0
fi

echo "The Ruby of the agent can't install CocoaPods. The step installs CocoaPods with a portable Ruby."

# A release of https://github.com/Homebrew/homebrew-portable-ruby. Change the checksums together with the version.
RUBY_VERSION="3.4.6"
case "$(uname -m)" in
  arm64)
    RUBY_PLATFORM="arm64_big_sur"
    RUBY_CHECKSUM="62fe925f284cc38aac68b9a42b02cd90de753f8832e8866be3fd60558dd70f67"
    ;;
  x86_64)
    RUBY_PLATFORM="el_capitan"
    RUBY_CHECKSUM="99bec6d4440dc4f114754f7b9e18d79258a6dacc4089a9a50638e22a1e8665d0"
    ;;
  *)
    echo "No portable Ruby is known for the architecture $(uname -m)." >&2
    exit 1
    ;;
esac

# The agent removes the temporary directory of the build, so the agent has no Ruby after the build
TOOLS="$(mktemp -d "${TMPDIR:-/tmp}/cocoapods.XXXXXX")"
ARCHIVE="$TOOLS/ruby.tar.gz"
curl --proto '=https' --tlsv1.2 -fsSL --retry 3 -o "$ARCHIVE" \
  "https://github.com/Homebrew/homebrew-portable-ruby/releases/download/$RUBY_VERSION/portable-ruby-$RUBY_VERSION.$RUBY_PLATFORM.bottle.tar.gz"
echo "$RUBY_CHECKSUM  $ARCHIVE" | shasum -a 256 -c -
tar -xzf "$ARCHIVE" -C "$TOOLS"
rm "$ARCHIVE"

# Without these variables, the gems go to the directory of the portable Ruby
unset GEM_HOME GEM_PATH
RUBY_BIN="$TOOLS/portable-ruby/$RUBY_VERSION/bin"
"$RUBY_BIN/gem" install cocoapods --no-document

# Only `pod` goes to the PATH, so the next steps use the other Ruby programs of the agent
mkdir "$TOOLS/bin"
cat > "$TOOLS/bin/pod" <<POD
#!/bin/sh
unset GEM_HOME GEM_PATH
exec "$RUBY_BIN/pod" "\$@"
POD
chmod +x "$TOOLS/bin/pod"
echo "##teamcity[setParameter name='env.PATH' value='$TOOLS/bin:$PATH']"
"$TOOLS/bin/pod" --version
