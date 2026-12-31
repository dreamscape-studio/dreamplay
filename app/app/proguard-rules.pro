# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in C:\tools\adt-bundle-windows-x86_64-20131030\sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

-dontobfuscate
# DreamPlay core is a library API surface: every core class is wired into
# the UI, and the dex-inventory gate (docs/RELEASE-E2.md) verifies each
# class is present in the shipped dex. Keep the API from R8 class merging
# so the inventory stays meaningful and profiles/plugins keep stable names.
-keep class com.dreamscape.dreamplay.core.** { *; }
-keep class com.dreamscape.dreamplay.DreamPlayActivity { *; }
-keep class com.dreamscape.dreamplay.DeviceProbe { *; }
-keep class com.dreamscape.dreamplay.DreamPlayStore { *; }
-keep class com.dreamscape.dreamplay.Integrations { *; }
-keep class com.dreamscape.dreamplay.compat2.** { *; }
-keep class com.dreamscape.dreamplay.diag.** { *; }
-keep class com.dreamscape.dreamplay.input.** { *; }
-keep class com.dreamscape.dreamplay.stream.** { *; }
-keep class com.dreamscape.dreamplay.mods.** { *; }
-keep class com.winlator.core.ComponentManifest { *; }
