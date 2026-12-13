package org.pocketide.pack.embedded.v1;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import org.pocketide.pack.embedded.v1.IEmbeddedCallback;

interface IEmbeddedBuild {
    int getProtocolVersion();
    void build(in Bundle request, in ParcelFileDescriptor source,
            in ParcelFileDescriptor firmware, IEmbeddedCallback callback);
    void cancel(String taskId);
}
