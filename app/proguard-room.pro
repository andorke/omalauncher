# R8 full mode strips the no-arg constructor Room 2.6.1 (via WorkManager 2.10.1) calls reflectively on RoomDatabase subclasses.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
