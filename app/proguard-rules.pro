# ---- 通用 ----
-dontwarn sun.misc.**
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod

# ---- Gson ----
# 数据模型靠反射序列化，字段名就是 JSON 的 key，必须保留
-keep class com.autoclicker.arknights.data.** { *; }
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# ---- 系统按清单名实例化的组件 ----
-keep class com.autoclicker.arknights.service.AutoClickAccessibilityService { *; }
-keep class com.autoclicker.arknights.service.FloatingWindowService { *; }

# ---- 自定义 View（布局反射构造） ----
-keep class com.autoclicker.arknights.ui.**View { *; }

# ---- 隐藏 API 反射（截图模块） ----
-dontwarn android.view.SurfaceControl
-dontwarn android.media.Image

# Gson 泛型：保留 TypeToken 子类的泛型签名（否则 R8 会裁掉 type argument）
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keepattributes Signature
