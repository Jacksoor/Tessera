# Translating Tessera

Tessera's translations live in the repository and change through pull requests; there is no
translation platform. See [CONTRIBUTING.md](../CONTRIBUTING.md#translations) for who may add a
language and how AI-assisted translations are handled.

## Where the texts are

| What | File |
|---|---|
| English (the source) | `app/src/main/res/values/strings.xml` |
| A translation | `app/src/main/res/values-xx/strings.xml`, e.g. `values-de`, `values-pt-rBR`, `values-zh-rCN` |
| Store listing (F-Droid) | `fastlane/metadata/android/<locale>/`: `title.txt`, `short_description.txt` (80 characters at most), `full_description.txt` |

Android's folder names use the language code, plus `-r` and the region where one is needed
(`values-pt-rBR`). Indonesian is `values-in`, Android's code for it. F-Droid's store folders are
named differently (`es-ES`, `ja-JP`, `ru-RU`, `zh-CN`, `pt-BR`, `id`, …).

Android falls back within a language: every Spanish locale (es-ES, es-MX, es-419, …) gets
`values-es`, and Portuguese users in Portugal get `values-pt-rBR` until someone adds
`values-pt-rPT`. `values-es` is written in Spain Spanish; a Latin American variant
(`values-b+es+419`) is welcome from a native speaker.

The English file has short comments for translators where a text is ambiguous: what a
placeholder stands for, where a word appears, or that a label must stay very short. Read them;
translations don't repeat them.

## Rules

- **Translate every string.** A translation has exactly the keys of `values/strings.xml`, no more
  and no fewer. Strings marked `translatable="false"` (the name Tessera) are left out.
- **Keep the format arguments.** `%1$s` is a text, `%1$d` a number. Each translation must contain
  the same placeholders as the English string; you may move them, because the number says which
  value goes where (`%2$s … %1$d`). `%%` is a literal percent sign.
- **Plurals:** `<plurals>` need exactly the quantities your language uses, each with the number in
  it (`%1$d`):

  | Language | Quantities |
  |---|---|
  | most languages (en, de, …) | `one`, `other` |
  | Spanish, French, Portuguese, Italian | `one`, `many`, `other` |
  | Russian, Ukrainian, Polish | `one`, `few`, `many`, `other` |
  | Chinese, Japanese, Korean, Indonesian | `other` |

  `one` is not always the number 1 (in Russian it also covers 21, 31, …), so keep the `%1$d` in it.
- **Escaping:** write `&amp;` for `&` and `&lt;` for `<`. A straight apostrophe needs a backslash
  (`\'`) and a straight double quote too (`\"`); typographic quotes and apostrophes (`„…“`, `«…»`,
  `’`) need nothing. A text that starts with `@` or `?` needs a backslash in front.
- **Spaces that must not break:** where your language puts a space before `%` ("110 %") or, as in
  French, before `: ; ! ?` and inside `« »`, use a non-breaking space (U+00A0, or U+202F), so a
  line never wraps there.
- **Names stay as they are:** Tessera, GitHub, NeoLauncher, Nova Launcher, Material You, file names
  such as `crash.txt`, and the English menu paths of other launchers in the import texts.
- **Use your platform's words.** Follow how Android itself says "App info", "Uninstall", "Home
  screen" or "Widgets" in your language, and keep the tone short and plain.

`TranslationsTest` (`./gradlew :app:testDebugUnitTest`) checks keys, placeholders and plural
quantities of every language, and `./gradlew :app:lintRelease` reports missing or extra
translations.

## Trying a translation

Tessera supports Android's per-app language (Android 13 and newer):

1. Build and install: `./gradlew :app:installDebug`.
2. Open Tessera's own **Settings › About › Language** (it opens Android's per-app language screen),
   or Android's **Settings › System › Languages › App languages › Tessera**, and pick the language. Tessera switches without changing the phone's
   language.
3. From a computer: `adb shell cmd locale set-app-locales app.tessera.launcher --locales de`
   (and `--locales ""` for the system language).

Look at the places where long words hurt first: the long-press menus, the drag targets at the top
while you drag an app (Remove, App info, Uninstall), the drawer's tab menu, the folder settings
dialog with its three preview buttons, and the edit-mode toolbar. Text should fit or end with "…";
if it wraps badly, a shorter wording is better than a smaller font.

## Adding a language

Only as a native speaker (see [CONTRIBUTING.md](../CONTRIBUTING.md#translations)). One pull request
with:

1. `app/src/main/res/values-xx/strings.xml`: every string of `values/strings.xml`, with the
   translator comments of the English file in mind.
2. `fastlane/metadata/android/<locale>/`: `title.txt` (Tessera), `short_description.txt` (80
   characters at most) and `full_description.txt`, translated from `en-US`. Mind F-Droid's folder
   name (`es-ES`, `ja-JP`, `zh-CN`, `id`, …), which differs from Android's.
3. `TranslationsTest`: the folder name in `shipped`, and the language's plural quantities in
   `pluralCategories` if they aren't `one` + `other`.
4. The language lists in `README.md` (Languages) and `CONTRIBUTING.md` (Translations).
5. Screenshots of the places listed above (long-press menu, drag targets, tab menu, folder
   dialog, edit-mode toolbar) in your language.
