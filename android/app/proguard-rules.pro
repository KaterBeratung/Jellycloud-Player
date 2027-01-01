# Ausnahmen fuer R8 (build.gradle). Die Bibliotheken (Compose, Media3, Cast, OkHttp, Coil, kotlinx) bringen ihre eigenen mit.

# Namen bleiben, wie sie sind: Fehlermeldungen und das Wiedergabe-Protokoll nennen Klassen; das Kuerzen braechte nur eine etwas kleinere Datei
-dontobfuscate

# Die Cast-Bibliothek findet diese Klasse nur ueber ihren Namen im Manifest (meta-data OPTIONS_PROVIDER_CLASS_NAME)
-keep class dev.jellycloud.player.app.CastOptionsProvider { <init>(); }
