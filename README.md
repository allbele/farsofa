# Farsofa

Source code of Farsofa, a PS5 remote play app for Meta Quest, built on the protocol library from
[chiaki-ng](https://github.com/chiaki-ng/chiaki-ng).

Not affiliated with, endorsed by, or sponsored by Sony Interactive Entertainment. "PlayStation",
"PS5" and "DualSense" are trademarks of their owner.

## Building

Requirements on macOS:

```sh
brew install openjdk@17 protobuf
brew install --cask android-commandlinetools
sdkmanager "platforms;android-35" "build-tools;35.0.0" "cmake;3.22.1" "ndk;28.2.13676358"

git submodule update --init --recursive

# The protobuf generator used by the library needs a Python with the protobuf module.
python3 -m venv .venv && .venv/bin/pip install protobuf
```

Build:

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
./gradlew :app:assembleRelease
```

Without a `keystore.properties` file the release APK is left unsigned; sign it with your own key
(`apksigner`) to install it.

## License

AGPL-3.0-only, see [LICENSE](LICENSE). chiaki-ng is AGPL-3.0-only. `third-party/opus` is the
unmodified Opus 1.5.2 release (BSD 3-clause, see its `COPYING`). The Lexend font is under the SIL
Open Font License (`third-party/lexend/OFL.txt`).
