# Required when release shrinking is enabled: native JSONJava binds this name.
-keep class org.drinkless.tdlib.JsonClient { *; }
-keep interface org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }
