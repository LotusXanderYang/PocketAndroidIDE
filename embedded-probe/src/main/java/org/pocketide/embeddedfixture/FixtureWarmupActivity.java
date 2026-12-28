package org.pocketide.embeddedfixture;

/** Mirrors the Arduino pack's cold-start entry point without compiling or opening USB. */
public final class FixtureWarmupActivity extends android.app.Activity {
    @Override public void onCreate(android.os.Bundle state){
        super.onCreate(state);
        finish();
    }
}
