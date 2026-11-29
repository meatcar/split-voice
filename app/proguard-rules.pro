# NOTE: Shizuku creates the UserService by class name in the shell process
-keep class com.github.meatcar.splitvoice.RouteService { <init>(...); }
# NOTE: keep names; stack traces in user diagnostics stay readable without a mapping file
-dontobfuscate
