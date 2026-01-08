## Project Notes (yarnlock-kt)

### Structure
- Kotlin Multiplatform library.
- Shared code in `src/commonMain/kotlin`.
- Tests in `src/commonTest/kotlin`.
- Group: `space.iseki.yarnlock`, Version: `0.1.39`, Artifact: `yarnlock-kt`.

### Yarn lock parser
- Main implementation: `src/commonMain/kotlin/YarnLockParser.kt`.
- Entry point: `parseYarnLock(bytes: ByteArray, fileLoc: String = "lockfile")`.
- Returns `ParseResult(type, obj)` with `ParseResultType` (`SUCCESS`, `MERGE`, `CONFLICT`).
- Ported from Yarn v1 parser (`parse.js`) with tokenizer + indentation-based parser.
- YAML fallback from JS is not implemented yet (no YAML dependency).
- Parsed values use `YarnValue` sealed types (string/boolean/number/object).
- Parse errors throw `ParseException` with `line`, `col`, `offset`, `fileLoc`.
- Kotlinx serialization enabled (`kotlinx-serialization-core` in common, JSON in JVM tests).

### Merge conflicts
- `hasMergeConflicts` checks `<<<<<<<`, `=======`, `>>>>>>>`.
- `parseWithConflict` merges two variants; on syntax error returns `CONFLICT`.

### Commands
- Run tests: `./gradlew allTests`.
- ABI validation: `./gradlew checkLegacyAbi` / `./gradlew updateLegacyAbi`.

### Test fixtures
- JVM fixtures in `src/jvmTest/resources/yarnlocks`.
