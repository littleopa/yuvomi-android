# JavaScript bridge methods are called by name from bridge.js
-keepclassmembers class io.github.littleopa.yuvomi.NativeBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
