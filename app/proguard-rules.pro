# WorkManager instantiates this persistent worker by class name from its database.
-keep class com.lotosi.app.data.LOTOSIAutomaticDrawSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
