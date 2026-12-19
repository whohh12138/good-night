# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# 保留设备所有者接收器及回调入口
-keep public class com.goodnight.AdminReceiver {
    public <init>();
    public void onReceive(android.content.Context, android.content.Intent);
    public void onEnabled(android.content.Context, android.content.Intent);
    public void onDisabled(android.content.Context, android.content.Intent);
}

# 保留 HiddenApiBypass 及其反射内部结构，确保 UsageStatsManager 隐藏 API 豁免在 Release R8 混淆后正常生效
-keep class org.lsposed.hiddenapibypass.** { *; }