package org.pocketide.pack.embedded.v1;
import android.os.Bundle;

oneway interface IEmbeddedCallback {
    void progress(String taskId, String message);
    void finished(in Bundle result);
}
