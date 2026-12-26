# Namen behalten, damit Fehlermeldungen lesbar bleiben
-dontobfuscate

# Der Rechenkern findet diese Methoden und den Fehler über ihren Namen
-keep class app.nacht.galerie.Kern { native <methods>; }
-keep class app.nacht.galerie.Kern$Fehler { <init>(java.lang.String); }
