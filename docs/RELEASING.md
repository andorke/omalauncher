# Выпуск GooseLauncher

1. Выбери чистую ревизию, увеличь versionCode и подготовь заметки `docs/releases/gooselauncher-<versionName>.md`. Сохрани `dev.gooselauncher` и прежний сертификат этой линии. Оригинальный Omalauncher живёт отдельно.
2. Собери `./gradlew :app:assembleFossRelease`. Без `keystore.properties` Gradle использует локальный отладочный ключ. Такой APK подходит только для тестов. Перед публикацией сверь сертификат независимо от файла, проверь ABI и состав через `scripts/quickstart.py --verify-only`, пройди инструкцию [INSTALL_AGENT.md](../INSTALL_AGENT.md) на чистом профиле и обновлении.
3. Для репетиции в доверенном репозитории вручную запусти workflow GooseLauncher на ветке или теге `v<versionName>` с выключенным publish. Нужны секреты GOOSE_KEYSTORE_BASE64, GOOSE_KEYSTORE_PASSWORD, GOOSE_KEY_ALIAS, GOOSE_KEY_PASSWORD и ожидаемый отпечаток GOOSE_CERTIFICATE_SHA256 в переменных. Для тега workflow сверяет версию. Для любого запуска проверяет заголовок APK, библиотеки, подпись, сохраняет APK, SHA256SUMS и карту R8, создаёт аттестацию. Для публикации дополнительно нужны тег `v<versionName>`, согласованный владелец, репозиторий в GOOSE_RELEASE_REPO и включённый publish. Сверь результирующий SHA перед распространением.
4. Обновление оригинала поверх форка не поддерживается. При несовпадении ключа или кода версии остановись, сохрани установленный пакет. Не предлагай удаление или сброс данных.

## Историческая инструкция Play для оригинального Omalauncher

Следующие шаги относятся к ветке оригинала. Их нельзя использовать для загрузки GooseLauncher в карточку Omalauncher.

The Play listing lives in `fastlane/metadata/android/en-US` (title, short and
full description, `changelogs/<versionCode>.txt`, images). Publishing runs
locally; only the maintainer can upload. Release builds are signed with the upload key described in
`keystore.properties` at the repo root (gitignored), otherwise with the debug
key, which Play rejects:

```properties
storeFile=../omalauncher-upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

`storeFile` is relative to the repo root; keep the keystore outside it.
fastlane needs the Play service-account key at `fastlane/play-store-key.json`
(gitignored).

```sh
./scripts/fetch-proot.sh                  # jniLibs aren't in git; a release build fails without them
./scripts/fetch-ghostty-vt.sh             # omaterminal's engine; without it the build has foot only
JAVA_HOME=<JDK 17> ./scripts/fetch-sherpa.sh  # voice's sherpa-onnx; the app doesn't build without it
bundle exec fastlane android metadata     # listing text and images only
bundle exec fastlane android internal     # build + upload to internal testing
bundle exec fastlane android promote      # internal -> production
bundle exec fastlane android deploy       # build + upload straight to production
git tag v<versionName> && git push origin v<versionName>
```

Before `deploy` or `promote`, run `scripts/release-smoke.sh <adb serial>` with the release APK
(`./gradlew :app:assembleFossRelease`) on a phone or emulator whose install has Linux, a coding
agent and settings changed from their defaults. It cold-starts the build many times in several
languages and fails on a crash. A debug build is not enough: 1.9.0's startup crash only showed
in a release build with Linux and an agent, in a language Parakeet knows.

The tag starts `.github/workflows/release.yml`: it runs the tests, builds the
signed APK and attaches it to a GitHub release with `SHA256SUMS` and the R8
`mapping.txt`, using `changelogs/<versionCode>.txt` as the notes (it fails
without one). That APK is the `foss` build, without Play's closed-source in-app
update library, so F-Droid can build the same thing; fastlane uploads the `play`
build. Their R8 mappings differ, so the release carries both:
`mapping-<version>.txt` for the APK and `mapping-play-<version>.txt`, which
retraces Play crashes (the workflow builds the play AAB for it; the same commit
gives the same mapping as the one fastlane uploaded). A trace's `r8-map-id`
matches the `# pg_map_id` at the top of the right one.

Bump `versionCode` for every upload and add its changelog. When releasing, add the
release's most important changes, from the commits since the last one, to
`CHANGELOG.md` under "Unreleased", and retitle that section with the version.

## Store assets

- `art/`: the SVG masters. `scripts/make-icons.sh` renders the app and agent
  icons from them, including the Play Store icon; the feature graphic is
  exported by hand to `fastlane/metadata/android/en-US/images/featureGraphic.png`.
- `store/screenshots/`: `frame.html` adds the captions and frames to the raw
  captures in `raw/`; `scripts/render-screenshots.sh` renders the Play
  screenshots from it (needs Google Chrome).
- `store/omalauncher.txt`: the source of the privacy policy that the
  listing links to. Upload the new version before releasing a build that
  changes what the app accesses.
- `store/foreground-service-demo.mp4`: the recording for Play's
  foreground-service declaration.

Widget store previews are made with `scripts/store-previews.sh`; see its header.
