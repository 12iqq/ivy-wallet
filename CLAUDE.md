# Working on Ivy Wallet UAE Edition

- Commit as the repo owner, not as Claude: run
  `git config user.name "12iqq"` and
  `git config user.email "71027322+12iqq@users.noreply.github.com"` before committing.
- No `Co-Authored-By` or `Claude-Session` lines in commit messages.
- Work goes straight to `main` (no pull requests). A release is published by bumping
  `version-name` / `version-code` in `gradle/libs.versions.toml`, with notes in
  `docs/release-notes/v<version>.md`.
- Versions: a normal release raises the last number (1.2.0 → 1.2.1 → 1.2.2). Raise the middle number
  (1.2 → 1.3) only when the owner says so, or for a really major change. `version-code` always goes up by 1.
- Never commit personal data (backups, SMS exports, statements); keep them out of the repo.
- No analytics, crash reporting or other libraries that send data off the phone. The phone app only downloads
  exchange rates, and the Windows app only the backup chosen with Connect Google Drive; keep PRIVACY.md true.
- Releases are signed with the private key in `release-key.jks.gpg`, which CI decrypts with the
  `RELEASE_KEY_PASSWORD` secret. Never commit a decrypted key (`sign.jks`) and never replace the key file:
  installed apps only accept updates signed with the same key.
- The desktop app is in `desktop/`, its own Gradle build (`cd desktop && ./gradlew test`). It compiles the
  phone's report maths from `feature/insights` (Axis, InsightsCalculator, ReportsCalculator, RecurringCharges) and
  its credit card maths from `shared/data/model` (CardDues, CardStatement, CreditCardCycle, CreditCardDetails),
  so keep those files free of Android imports. Each release also gets the Windows installer, with the same
  version number as the phone app.
