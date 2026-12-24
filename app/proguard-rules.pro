# PixelEngine release rules. JNI entry points are looked up by name from native code.
-keepclasseswithmembernames class com.pixelengine.engine.NativeEngine { native <methods>; }
-keep class com.pixelengine.engine.NativeProgress { *; }
