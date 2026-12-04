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
(`values-pt-rBR`). Indonesian is `values-in`, Android's code for it.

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
- **Escaping:** write `&amp;` for `&`. A straight apostrophe needs a backslash (`\'`) and a straight
  double quote too (`\"`); typographic quotes and apostrophes (`„…“`, `«…»`, `’`) need nothing.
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
2. Open **Settings › About › Language** in Tessera (or Android's **Settings › System › Languages ›
   App languages › Tessera**) and pick the language. Tessera switches without changing the phone's
   language.
3. From a computer: `adb shell cmd locale set-app-locales app.tessera.launcher --locales de`
   (and `--locales ""` for the system language).

Look at the places where long words hurt first: the long-press menus, the drag targets at the top
while you drag an app (Remove, App info, Uninstall), the drawer's tab menu, the folder settings
dialog with its three preview buttons, and the edit-mode toolbar. Text should fit or end with "…";
if it wraps badly, a shorter wording is better than a smaller font.

A new language also needs its folder name in `shipped` in `TranslationsTest`, and its plural
quantities in the table there if they differ from `one` + `other`.
