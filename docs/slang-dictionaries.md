# Offline social slang dictionaries

AI Player normalizes selected expressions into standard wording **in the source language** before M2M100 inference or ML Kit fallback. Original Telegram posts, transcript cues, manual edits and cue timestamps are retained. TTS receives the resulting translation through the existing pipeline. This does not correct speech-recognition errors.

## Starter release

| Source language | Entries | Initially enabled |
| --- | ---: | --- |
| Chinese (`zh`) | 36 | Yes |
| English (`en`) | 50 | Yes |
| Japanese (`ja`) | 17 | No |
| Korean (`ko`) | 20 | No |
| Vietnamese (`vi`) | 24 | No |

These 147 original starter mappings are deliberately small. They are not a comprehensive slang corpus or evidence of measured translation-quality gains. Chinese numeric codes, Japanese `草`, and broadly ambiguous forms are excluded. The `conservative` review flag records eligibility for the rule engine; it does not certify independent human linguistic review. Expand the starter packs only after bilingual review and comparison with translations without normalization.

Settings → Slang dictionaries provides a global switch, per-language switches, versions/counts, download/update and removal. Changes affect new translation jobs; queued and running jobs keep their captured dictionary snapshot. Existing saved subtitle translations remain intact; use the existing translate-again action to regenerate them. The Telegram persistent cache and subtitle client's in-memory cache include a content hash of all active dictionaries. Original source text remains the cache fingerprint.

The bundled seeds work offline. Download/update fetches the corresponding JSON from `main/app/src/main/assets/slang/` in this repository over HTTPS. Therefore the first remote update becomes available after these files reach `main`. Data-only updates need no APK release. Downloads run off the UI thread, reject redirects, use connect/read timeouts, and limit payloads to 512 KiB. The full pack is validated before replacing the previous saved data. Failure retains the previous pack. Removal disables the language and deletes its downloaded data; the small bundled seed remains available for offline re-enabling. Factory reset clears the preferences and restores starter defaults.

## Pack format

```json
{
  "schema": 1,
  "language": "en",
  "version": "2026.12.16.1",
  "license": "CC0-1.0",
  "source": "Original mappings by the dictionary maintainer",
  "entries": [{
    "forms": ["idk"],
    "standard": "I do not know",
    "standalone": true,
    "ignoreCase": true,
    "context": [],
    "exclude": [],
    "review": "conservative",
    "example": "idk"
  }]
}
```

- A pack contains 1–2,000 entries. Each entry has at most 16 forms; forms are literal strings, not regexes. Versions contain 1–40 ASCII letters, digits, dots, underscores or hyphens. Text, examples and context terms have bounded lengths.
- Matching uses the longest form first and one pass; replacement output is never interpreted as another slang expression. Unicode letters, combining marks, digits and underscores participate in word boundaries.
- `standalone: true` requires whole-token boundaries. Chinese entries can use `false` to touch CJK characters while still avoiding Latin identifiers and numbers.
- Nonempty `context` requires at least one literal, case-insensitive substring in the same sentence. Any matching `exclude` blocks the entry. These are explicit rules, not semantic disambiguation; uncertain expressions should be omitted.
- URLs, handles, hashtags, email addresses, file-like identifiers, inline code and fenced code are protected by the normalizer. Telegram also excludes code spans from model input before splitting, along with its existing URL/mention/emoji protections. Unknown expressions pass through.
- Each pack carries provenance and a license. The initial mappings are original project-authored data dedicated under CC0-1.0. Do not copy definitions or examples from third-party dictionaries without permission compatible with distribution.

## Validation

`SlangNormalizerTest` runs the shared `SlangDictionaryChecks` on the JVM. Checks cover all starter mappings, Unicode boundaries, longest phrases, non-cascading replacements, sentence-scoped context/exclusions, protected text, invalid schemas/languages/versions, duplicate forms, size limits and content-hash changes.

The same checks can run independently of Gradle by compiling `SlangNormalizer`, `SlangPack` and `SlangDictionaryChecks` against `org.json`, then invoking `com.aiplayer.android.SlangDictionaryChecks app/src/main/assets/slang` from the repository root. Normal verification remains `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`.

Before enabling larger packs, compare real Telegram posts and video cues with the feature enabled and disabled. Include literal uses of ambiguous words, mixed-language text, names, code, numbers and ordinary sentences. Measure semantic improvement, false substitutions and latency on the Redmi Turbo 4 Pro. No end-to-end translation-quality or device-performance result is claimed by the starter tests.
