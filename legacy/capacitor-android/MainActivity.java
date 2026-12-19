package com.seedzero.app;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(AppUpdaterPlugin.class);
        registerPlugin(LocalAIPlugin.class);
        registerPlugin(DeviceControlPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
