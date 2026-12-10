# App-specific R8 keep rules for the release build.
# Library rules (Ktor, kotlinx.serialization, Compose, Credential Manager, Google ID) are
# provided as consumer rules by the libraries themselves. Add keeps here only when a
# release-only crash or missing-class report shows reflection-based code being stripped.

# Keep source file and line numbers so release stack traces stay readable in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
