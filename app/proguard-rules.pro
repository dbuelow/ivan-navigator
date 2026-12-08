# Mapsforge loads some theme classes/resources via reflection
-keep class org.mapsforge.** { *; }
-dontwarn org.mapsforge.**
# androidsvg (SVG symbols of the map theme)
-keep class com.caverock.androidsvg.** { *; }
-dontwarn com.caverock.androidsvg.**
# Optional Mapsforge dependencies not used on Android
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
