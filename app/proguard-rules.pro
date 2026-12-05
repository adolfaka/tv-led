# The entry point for app_process: the class and main must keep their names.
-keep class io.tvled.grabber.Grabber { public static void main(java.lang.String[]); }
-keepclassmembers class io.tvled.grabber.Grabber { public static final int MAGIC; }

# The Matter SDK's native code finds its Java classes, fields and callbacks by name.
-keep class chip.** { *; }
-keep class matter.** { *; }
-dontwarn chip.**
-dontwarn matter.**
-dontwarn javax.annotation.**
