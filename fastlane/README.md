# Fastlane metadata for F-Droid

F-Droid can read this tree directly from tagged application source releases.
Keep metadata that describes the app here rather than duplicating it in
`fdroiddata`. For the five storefront languages documented in `play-store/descriptions/`, the localized `short_description.txt` and `full_description.txt` are kept in sync with that directory. Russian and Turkish metadata are maintained directly in Fastlane.

Current locales:
- `en-US`
- `fr-FR`
- `es-ES`
- `de-DE`
- `it-IT`
- `ru-RU`
- `tr-TR`

For each Android release, add a changelog file whose filename is the numeric
`versionCode`, not the semantic `versionName`.

Run `./scripts/validate-fdroid-metadata.sh` before tagging a release.
