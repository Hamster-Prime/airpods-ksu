# 入口类由 META-INF/xposed/java_init.list 按名称引用。
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep class com.airpodsksu.xposed.ModuleMain { *; }
-keep class com.airpodsksu.xposed.ArtProvider { *; }
