# 夜空英语的 ProGuard 和 R8 混淆规则
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# 保留 kotlinx.serialization 查找序列化器所需的伴生对象和生成类。
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.wordbar.**$$serializer { *; }
-keepclassmembers class io.github.wordbar.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.wordbar.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 保留 Room 数据库子类和实体。
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Glance 通过反射无参构造桌面组件的操作回调。
-keep class io.github.wordbar.widget.** implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# WorkManager 通过反射调用刷新任务的双参数构造函数。
-keep class io.github.wordbar.widget.WidgetRefreshWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class io.github.wordbar.update.ReleaseCheckWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
