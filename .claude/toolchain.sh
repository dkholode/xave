if [ -n "$ZSH_VERSION" ]; then
  setopt nonomatch shwordsplit
  unalias -m '*'
fi
for dir in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
  if [ -z "$ANDROID_HOME" ] && [ -d "$dir" ]; then export ANDROID_HOME="$dir"; fi
done
for dir in /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17 /usr/lib/jvm/java-17-openjdk-amd64; do
  if [ -z "$JAVA_HOME" ] && [ -d "$dir" ]; then export JAVA_HOME="$dir"; fi
done
if [ -d "$ANDROID_HOME/platform-tools" ]; then export PATH="$PATH:$ANDROID_HOME/platform-tools"; fi
