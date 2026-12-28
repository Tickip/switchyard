# Translating Switchyard

Switchyard's source language is English. A complete Spanish (es) UI resource
translation is included as a first real localization, prepared for contributor
review. It is not a claim of professional translation certification or
successful device testing. Android 13 and later expose English and Spanish in
the system App languages settings; older devices use the system language. Other
languages fall back to English where there is no app translation.

## Add or maintain a translation

1. Start with these two English resource files:
   - Shared application: android/app/src/main/res/values/strings.xml
   - GitHub updater only: android/app/src/github/res/values/update_strings.xml

   Copy the files into the corresponding values-<locale> directories. Use
   Android's locale qualifiers, such as values-fr or values-b+pt+BR. Keep
   the original English files as the complete fallback. Do not add updater
   resources to the store-only source set.
2. Translate the text, not the resource key or enclosing XML. Leave
   translatable="false" resources out of the translated files: the application
   name, example addresses and close mark use the default value unchanged.
   Keep technical strings such as HTTP, HTTPS, /login, /alerts, WebView,
   PrusaLink, JSON, GitHub and F-Droid accurate.
3. Keep positional format arguments intact: %1$s is the first string,
   %2$d is the second integer, and %% produces a literal percent. Arguments
   may be reordered to suit the language. Preserve every argument, even in
   warnings and plurals; never convert a number to fixed text. Keep \n where
   paragraph separation improves readability. Escape XML special characters
   and Android string escapes as required. Use real target-language plural
   categories (always other, Spanish one and other). Keep string-array
   item count and order; translate each label without changing its indexed
   meaning or resource references. In particular, the ten site icon colour
   labels map to fixed colour indices: do not rearrange them. Do not translate names,
   addresses, filenames, passwords, keys, JSON fields, URLs or protocol values
   supplied by the user or website at runtime.
4. Keep the distinction between website notification permissions and
   separate device alerts; a private backup and sanitized sharing copy;
   starting with fresh browser storage and confirmed physical deletion;
   cleartext/HTTPS; external browser sessions and Switchyard sessions;
   saved logins and current authenticated cookies. Never soften or omit the
   warnings about private addresses, credentials, access tokens, downloads,
   unknown certificates, or irreversible replacement of a list. Check button
   names mentioned in instructional text agree with the actual translated
   buttons. Prefer clear, native phrasing over word-by-word translation.
5. Validate from the repository root:

       python3 tools/check_localizations.py --locale es
       python3 -m unittest discover -s tools -p test_check_localizations.py

   Substitute the new directory qualifier for es. The checker compares all
   keys, format tokens, string-array order/length and plural availability, including the
   separately maintained GitHub strings. For additional languages, review
   required plural categories against Android/CLDR; the checker permits
   language-specific forms but requires other.
6. When the locale is complete, reviewed and tested, add its BCP 47 language
   tag to android/app/src/main/res/xml/locales_config.xml. Keep debug
   pseudolocales out of this production list. Run the Android debug builds,
   unit tests and lint for both distributions under the coordinated test gate:

       cd android
       ./gradlew assembleDebug testDebugUnitTest lintDebug
       ./gradlew -Pfdroid=true assembleFdroidDebug testFdroidDebugUnitTest lintFdroidDebug

   Have a fluent reviewer check wording, grammar, regional accessibility
   terminology, and the safety-sensitive messages in context before claiming
   that locale has received native review.

## RTL and expanded-text check

The manifest supports RTL and layouts use start/end rather than physical
left/right attributes. The switch-button placement choices intentionally mean
physical top/bottom/left/right positions. Page directions in the editable URL
fields and Page Tools are explicitly left-to-right. Display-only URL
interpolations use the platform BidiFormatter with an LTR heuristic; user
labels use text-direction detection. Existing user-supplied directional
controls are rendered as visible escape codes in those display copies.
Original values stay unchanged for editing, URI handling, clipboard, backup,
site matching and browser intents. Do not accidentally use wrapped display
strings for any of those operations.

The debug variant enables Android's English (XA) expansion and Arabic (XB)
RTL pseudolocales. They are development aids, not actual translations. Follow
the [Android pseudolocale guide](https://developer.android.com/guide/topics/resources/pseudolocales)
to enable developer options and select English (XA) or Arabic (XB) in language
preferences. Reset the app language to the system default first if using
Android 13 per-app languages.

Use fictional local demo sites only; never provide private real addresses or
credentials to screenshots, logs or test files. In light and dark mode, at a
narrow phone width, large font, and with TalkBack/keyboard controls, check:

- Spanish locale in both distributions: first run, list, grouped/searchable
  picker, editing (including icon-picker warnings, privacy text and colour
  labels in their original order), all confirmation buttons, back navigation,
  settings and updater (GitHub only). Check single/plural notifications and downloads.
- English XA: long site names, settings paragraphs, multi-button confirmations,
  progress bars, page tools, held-link and picture menus, share/add/replace
  dialogs. Changing theme or language with a context menu open dismisses
  the old native menu without reloading the WebView. No clipping, obscured
  controls, or unexpanded app-owned prose.
- Arabic XB and an actual Arabic/Hebrew system locale using English fallback:
  mirrored layout, start/end alignment, focus order, list search and reorder,
  notice titles and button rows. Do not infer RTL quality from visual mirroring
  alone.
- Use a synthetic address such as https://example.com:8443/portal?q=abc%20def#section
  inside a sentence and on its own. Verify the address is in logical order in
  add/share/link/certificate/HTTP/login/clear-data/browser/download prompts,
  the held-link/picture confirmation, and the saved-site browser fallback
  for failed generated exports,
  site rows and the sanitized preview. Test an RTL site name and filename, then
  check the adjacent punctuation and URL remain distinguishable. Confirm that
  copying or opening the Page Tools URL, saving/editing, and exporting a list
  yields the exact original values, not inserted direction marks.
- Confirm a displayed directional override in a fictional name cannot rearrange
  its surrounding hostname or warning. Check the name remains unchanged in
  the editor and recovery backup.
- Check crash-report preview and local-only/no-upload language, private vs
  sanitized export, and background alert warnings still convey all constraints.

Static audit: Android layout text, hints and accessibility descriptions use
resource references; primary URL interpolation points are isolated; no
hardcoded physical left/right layout attributes were found. Stable protocol
terms, technical crash-report payload fields (the report preview is localized),
diagnostic codes, Android/website-supplied errors and website contents are not
translated app prose. Static checks do not verify actual screen rendering.
Spanish, pseudolocale and RTL device smoke tests plus fluent review remain
outstanding until performed on the built app.

References: [localizing Android apps](https://developer.android.com/guide/topics/resources/localization),
[Android RTL and language support](https://developer.android.com/training/basics/supporting-devices/languages),
[per-app languages](https://developer.android.com/guide/topics/resources/app-languages).
