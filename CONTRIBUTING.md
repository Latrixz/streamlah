# Contributing to Streamlah

Bug reports, ideas, better translations and code are all welcome.

## Bugs and ideas

Open a [GitHub issue](https://github.com/Latrixz/streamlah/issues), one for each bug or idea, or come to [Discord](https://discord.gg/8nm4Y8nuhu). For a bug, say:

- your device and its system (for example Android TV 11, iPhone on iOS 18, Windows 11)
- Streamlah's version
- the source or extension, and the title, if it happens with one
- the steps that lead to it, what you expected and what happened instead

A screenshot or a short recording helps. Hide anything private in it first: sync codes, passwords, playlist addresses.

If a source stops working everywhere, CloudStream included, the fault is usually in its extension: tell whoever makes it.

## Translations

If a phrase reads wrong in your language, open an issue with the phrase, the language and what it should say. You don't need to code.

To change it yourself, the phrases are in `shared/src/commonMain/composeResources/files/lang/<code>.json`, and [WORDS.md](tools/l10n/WORDS.md) says what some of the words mean in the app. Keep `{1}` and `{2}` as they are.

## Code

**For anything big, open an issue first**, so we can agree on it before you spend time. Small fixes can come straight as a pull request.

[Building from source](README.md#building-from-source) says how to build for each device. No API keys are needed: without them, Explore asks for a TMDB key of your own and the trackers are off.

### What a change needs

- **One thing in each pull request**, with a line or two on what it does and which devices you tried it on.
- **Words on the screen** are written `tr("English phrase")` and translated into every language the app has. If you can't translate them, say so in the pull request and we'll sort it out there.
- **It works everywhere it is shown**: by touch, with a mouse, and with a TV remote's arrows.
- **What a person keeps or chooses** syncs and backs up (`Sync.kt`, `Backup.kt`), with a case in `SyncTest`. What belongs to one device (its screen, network, downloads, player) stays out.
- **A new setting** can be found by Settings' search: add it to `SettingsIndex.kt`.
- **Never commit keys, passwords or sign-ins.**

Run these tests before you send it, and those of the part you changed:

```sh
./gradlew :shared:jvmTest --tests '*LangTest*' --tests '*SettingsFoundTest*' --tests '*SyncTest*'
```

### How it is merged

The code here on GitHub is published as snapshots from the repository Streamlah is developed in. An accepted pull request is therefore added there by hand, with credit to you, and arrives here with the next snapshot. Your pull request is then closed rather than shown as "merged".

## Licence

Streamlah is under the [GNU General Public License v3.0](LICENSE), and what you contribute is under the same licence. If you bring in code from another project, say where it is from and what its licence is.
