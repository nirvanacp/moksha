# JNI symbols and callbacks use these JVM class and method names.
-keep class computer.nirvana.moksha.runtime.RendererBridge { native <methods>; }
-keep class computer.nirvana.moksha.runtime.PackagedServelet { native <methods>; }
-keep class computer.nirvana.moksha.runtime.AppDocuments { native <methods>; }
-keep class computer.nirvana.moksha.runtime.ReceiptStore { native <methods>; }
-keep class computer.nirvana.moksha.NativeBridge {
    native <methods>;
    public static void onDiagnostic(java.lang.String);
    public static void onStorageResult(java.lang.String);
    public static void onServeletResult(java.lang.String);
}
