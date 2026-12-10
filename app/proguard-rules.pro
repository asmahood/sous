# R8 rules for the release build. Room, Hilt, DataStore, Navigation and kotlinx.serialization ship
# their own consumer rules; only what they don't cover belongs here, each with the reason.

# Keep file names and line numbers so release stack traces map back with mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
