package com.seedzero.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.system.Os;
import android.util.Log;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONObject;

@CapacitorPlugin(name = "LocalAI")
public class LocalAIPlugin extends Plugin {
    private static final boolean NATIVE_ENGINE_AVAILABLE;

    static {
        boolean available = false;
        try {
            System.loadLibrary("seedzero");
            available = true;
        } catch (UnsatisfiedLinkError | SecurityException error) {
            Log.e("SeedZeroLocalAI", "Could not load the local inference engine.", error);
        }
        NATIVE_ENGINE_AVAILABLE = available;
    }

    private static final String PREFS_NAME = "seedzero_local_ai";
    private static final String MODEL_NAME_KEY = "model_name";
    private static final String PERFORMANCE_KEY = "performance";
    private static final String MODEL_FILE_NAME = "language-model.gguf";
    private static final long MAX_MODEL_BYTES = 4L * 1024L * 1024L * 1024L;
    private static final long MIN_FREE_BYTES = 64L * 1024L * 1024L;
    private static final long PROGRESS_INTERVAL_BYTES = 16L * 1024L * 1024L;

    private native boolean nativeLoad(String path);
    private native int nativeGenerate(String[] roles, String[] contents, int threads, int maxTokens);
    private native void nativeStop();
    private native void nativeResetStop();
    private native void nativeUnload();

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ByteArrayOutputStream generatedBytes = new ByteArrayOutputStream();

    private volatile boolean busy = false;
    private volatile boolean generating = false;
    private volatile boolean loaded = false;
    private volatile boolean destroyed = false;

    private File modelFile;
    private SharedPreferences preferences;

    private final Runnable idleUnload = () -> {
        if (busy || destroyed || !loaded) return;
        try {
            worker.execute(() -> {
                if (!busy && !destroyed && loaded) {
                    if (NATIVE_ENGINE_AVAILABLE) nativeUnload();
                    loaded = false;
                    notifyStatusChanged();
                }
            });
        } catch (RuntimeException ignored) {
            // The Activity may be shutting down.
        }
    };

    @Override
    public void load() {
        super.load();
        modelFile = new File(getContext().getFilesDir(), MODEL_FILE_NAME);
        preferences = getContext().getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
        File abandonedImport = new File(modelFile.getParentFile(), MODEL_FILE_NAME + ".tmp");
        if (abandonedImport.exists()) abandonedImport.delete();
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        call.resolve(statusObject());
    }

    @PluginMethod
    public void chooseModel(PluginCall call) {
        if (!NATIVE_ENGINE_AVAILABLE) {
            call.reject("The local inference engine is unavailable in this app build.", "LOCAL_AI_ENGINE_UNAVAILABLE");
            return;
        }
        if (!beginWork()) {
            call.reject("Seed Zero is busy. Wait for the current operation to finish.", "LOCAL_AI_BUSY");
            return;
        }
        mainHandler.removeCallbacks(idleUnload);

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_TITLE, "Choose an instruction/chat GGUF model");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
            "application/octet-stream",
            "application/x-gguf",
            "application/x-binary"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivityForResult(call, intent, "modelPickerResult");
        } catch (Exception error) {
            finishWork();
            if (loaded && !destroyed) scheduleIdleUnload(120_000L);
            call.reject("Could not open the Android file picker.", "MODEL_PICKER_FAILED", error);
        }
    }

    @ActivityCallback
    private void modelPickerResult(PluginCall call, ActivityResult result) {
        if (call == null) {
            finishWork();
            return;
        }
        if (result == null || result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) {
            finishWork();
            if (loaded && !destroyed) scheduleIdleUnload(120_000L);
            call.resolve(new JSObject().put("cancelled", true));
            return;
        }

        final Uri uri = result.getData().getData();
        final String displayName = getDisplayName(uri);
        mainHandler.removeCallbacks(idleUnload);
        try {
            worker.execute(() -> importModel(call, uri, displayName));
        } catch (RuntimeException error) {
            finishWork();
            call.reject("Could not start model import.", "MODEL_IMPORT_FAILED", error);
        }
    }

    private void importModel(PluginCall call, Uri uri, String displayName) {
        File temporary = new File(modelFile.getParentFile(), MODEL_FILE_NAME + ".tmp");
        try {
            if (!NATIVE_ENGINE_AVAILABLE) {
                throw new IllegalStateException("The local inference engine is unavailable in this app build.");
            }
            File parent = modelFile.getParentFile();
            if (parent == null || !parent.isDirectory()) {
                throw new IllegalStateException("Seed Zero could not access its private model storage.");
            }

            long expectedBytes = getContentSize(uri);
            if (expectedBytes > MAX_MODEL_BYTES) {
                throw new IllegalArgumentException("That model is larger than the 4 GB import limit.");
            }
            if (expectedBytes > 0 && parent.getUsableSpace() < expectedBytes + MIN_FREE_BYTES) {
                throw new IllegalStateException("There is not enough free storage to import this model.");
            }

            long total = 0;
            long lastProgress = 0;
            try (InputStream input = getContext().getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(temporary, false)) {
                if (input == null) throw new IllegalStateException("Android could not read that file.");

                byte[] header = new byte[4];
                int headerBytes = 0;
                while (headerBytes < header.length) {
                    int read = input.read(header, headerBytes, header.length - headerBytes);
                    if (read < 0) break;
                    headerBytes += read;
                }
                if (headerBytes != 4 || header[0] != 'G' || header[1] != 'G' || header[2] != 'U' || header[3] != 'F') {
                    throw new IllegalArgumentException("Choose a compatible GGUF model file.");
                }

                output.write(header);
                total = header.length;
                byte[] buffer = new byte[1024 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_MODEL_BYTES) {
                        throw new IllegalArgumentException("That model is larger than the 4 GB import limit.");
                    }
                    if (parent.getUsableSpace() < read + MIN_FREE_BYTES) {
                        throw new IllegalStateException("Device storage is nearly full; the model import was stopped.");
                    }
                    output.write(buffer, 0, read);
                    if (total - lastProgress >= PROGRESS_INTERVAL_BYTES) {
                        lastProgress = total;
                        emitImportProgress(total, expectedBytes);
                    }
                }
                output.getFD().sync();
            }

            if (total <= 4) throw new IllegalArgumentException("The selected model file is empty.");

            nativeUnload();
            loaded = false;
            boolean valid = nativeLoad(temporary.getAbsolutePath());
            nativeUnload();
            if (!valid) {
                throw new IllegalArgumentException("The GGUF model could not be loaded. Try a smaller instruction/chat model that fits this phone's RAM.");
            }

            Os.rename(temporary.getAbsolutePath(), modelFile.getAbsolutePath());
            preferences.edit()
                .putString(MODEL_NAME_KEY, displayName)
                .apply();

            JSObject result = new JSObject();
            result.put("cancelled", false);
            result.put("modelImported", true);
            result.put("modelName", displayName);
            finishWork();
            resolveOnMainThread(call, result);
        } catch (Exception error) {
            if (NATIVE_ENGINE_AVAILABLE) nativeUnload();
            loaded = false;
            if (temporary.exists()) temporary.delete();
            finishWork();
            rejectOnMainThread(call, safeMessage(error), "MODEL_IMPORT_FAILED");
        }
    }

    @PluginMethod
    public void generate(PluginCall call) {
        if (!NATIVE_ENGINE_AVAILABLE) {
            call.reject("The local inference engine is unavailable in this app build.", "LOCAL_AI_ENGINE_UNAVAILABLE");
            return;
        }
        final String question = call.getString("question", "").trim();
        if (question.isEmpty()) {
            call.reject("Enter a message first.", "EMPTY_MESSAGE");
            return;
        }
        if (question.length() > 1200) {
            call.reject("Keep the message under 1,200 characters.", "MESSAGE_TOO_LONG");
            return;
        }
        if (!modelFile.isFile()) {
            call.reject("Import a GGUF model before asking the local AI.", "MODEL_NOT_IMPORTED");
            return;
        }
        if (!beginWork()) {
            call.reject("Seed Zero is busy. Wait for the current operation to finish.", "LOCAL_AI_BUSY");
            return;
        }

        final JSArray history = call.getArray("history", new JSArray());
        final int threadCount = getThreadCount();
        final int tokenLimit = getTokenLimit();
        mainHandler.removeCallbacks(idleUnload);
        generating = true;
        nativeResetStop();

        try {
            worker.execute(() -> generateReply(call, question, history, threadCount, tokenLimit));
        } catch (RuntimeException error) {
            generating = false;
            finishWork();
            call.reject("Could not start local generation.", "LOCAL_AI_FAILED", error);
        }
    }

    private void generateReply(PluginCall call, String question, JSArray history, int threadCount, int tokenLimit) {
        int result = -1;
        try {
            if (!loaded) {
                loaded = nativeLoad(modelFile.getAbsolutePath());
                notifyStatusChanged();
            }
            if (!loaded) {
                rejectOnMainThread(call, "The model could not be loaded. It may be too large for available RAM or incompatible with this engine.", "MODEL_LOAD_FAILED");
                return;
            }

            int turns = Math.min(6, history == null ? 0 : history.length());
            do {
                generatedBytes.reset();
                String[][] messages = buildMessages(question, history, turns);
                result = nativeGenerate(messages[0], messages[1], threadCount, tokenLimit);
                if (result != -5 || turns == 0) break;
                turns--;
            } while (true);

            String answer = new String(generatedBytes.toByteArray(), StandardCharsets.UTF_8).trim();
            if (result < 0) {
                String message = result == -5
                    ? "The prompt is too long for this model's context window. Clear some chat history or send a shorter message."
                    : "Local model generation failed (engine code " + result + "). Try a smaller instruction/chat GGUF model.";
                rejectOnMainThread(call, message, result == -5 ? "CONTEXT_TOO_LONG" : "LOCAL_AI_FAILED");
                return;
            }

            JSObject response = new JSObject();
            response.put("text", answer);
            response.put("stopped", result == 1);
            response.put("modelName", preferences.getString(MODEL_NAME_KEY, MODEL_FILE_NAME));
            resolveOnMainThread(call, response);
        } catch (Exception error) {
            rejectOnMainThread(call, "Local generation failed. " + safeMessage(error), "LOCAL_AI_FAILED");
        } finally {
            generating = false;
            finishWork();
            if (loaded && !destroyed) scheduleIdleUnload(120_000L);
            if (!destroyed) notifyStatusChanged();
        }
    }

    private String[][] buildMessages(String question, JSArray history, int turns) {
        ArrayList<String> roles = new ArrayList<>();
        ArrayList<String> contents = new ArrayList<>();
        roles.add("system");
        contents.add(
            "You are Seed Zero, a friendly personal AI that runs locally on this device. " +
            "Use simple natural English, keep replies clear and useful, and follow the supplied conversation. " +
            "Ask relevant follow-up questions when helpful. If you are unsure, say so instead of inventing facts. " +
            "Do not claim personal experiences, feelings, or memories outside this supplied conversation."
        );

        int length = history == null ? 0 : history.length();
        int start = Math.max(0, length - turns);
        for (int i = start; i < length; i++) {
            try {
                JSONObject turn = history.getJSONObject(i);
                String user = safeText(turn.optString("user", ""), 1200);
                String assistant = safeText(turn.optString("ai", ""), 1600);
                if (!user.isEmpty() && !assistant.isEmpty()) {
                    roles.add("user");
                    contents.add(user);
                    roles.add("assistant");
                    contents.add(assistant);
                }
            } catch (Exception ignored) {
                // Skip malformed local history entries.
            }
        }

        roles.add("user");
        contents.add(safeText(question, 1200));
        return new String[][] { roles.toArray(new String[0]), contents.toArray(new String[0]) };
    }

    @PluginMethod
    public void stop(PluginCall call) {
        if (NATIVE_ENGINE_AVAILABLE && generating) nativeStop();
        call.resolve(new JSObject().put("stopping", generating));
    }

    @PluginMethod
    public void unload(PluginCall call) {
        if (!beginWork()) {
            call.reject("Seed Zero is busy. Wait for the current operation to finish.", "LOCAL_AI_BUSY");
            return;
        }
        mainHandler.removeCallbacks(idleUnload);
        try {
            worker.execute(() -> {
                try {
                    if (NATIVE_ENGINE_AVAILABLE) nativeUnload();
                    loaded = false;
                    finishWork();
                    resolveOnMainThread(call, statusObject());
                } catch (Exception error) {
                    rejectOnMainThread(call, "Could not unload the model from memory.", "MODEL_UNLOAD_FAILED");
                } finally {
                    finishWork();
                }
            });
        } catch (RuntimeException error) {
            finishWork();
            call.reject("Could not unload the model.", "MODEL_UNLOAD_FAILED", error);
        }
    }

    @PluginMethod
    public void removeModel(PluginCall call) {
        if (!beginWork()) {
            call.reject("Seed Zero is busy. Wait for the current operation to finish.", "LOCAL_AI_BUSY");
            return;
        }
        mainHandler.removeCallbacks(idleUnload);
        try {
            worker.execute(() -> {
                try {
                    if (NATIVE_ENGINE_AVAILABLE) nativeUnload();
                    loaded = false;
                    if (modelFile.exists() && !modelFile.delete()) {
                        throw new IllegalStateException("Seed Zero could not remove the stored model file.");
                    }
                    preferences.edit().remove(MODEL_NAME_KEY).apply();
                    finishWork();
                    resolveOnMainThread(call, statusObject());
                } catch (Exception error) {
                    rejectOnMainThread(call, safeMessage(error), "MODEL_REMOVE_FAILED");
                } finally {
                    finishWork();
                }
            });
        } catch (RuntimeException error) {
            finishWork();
            call.reject("Could not remove the stored model.", "MODEL_REMOVE_FAILED", error);
        }
    }

    @PluginMethod
    public void setPerformance(PluginCall call) {
        String mode = call.getString("mode", "balanced");
        if (!"battery".equals(mode) && !"balanced".equals(mode) && !"performance".equals(mode)) {
            call.reject("Choose Battery saver, Balanced, or Performance.", "INVALID_PERFORMANCE_MODE");
            return;
        }
        preferences.edit().putString(PERFORMANCE_KEY, mode).apply();
        call.resolve(statusObject());
    }

    public void onToken(byte[] bytes) {
        if (destroyed || bytes == null || bytes.length == 0) return;
        generatedBytes.write(bytes, 0, bytes.length);
        final String text = new String(generatedBytes.toByteArray(), StandardCharsets.UTF_8);
        final JSObject event = new JSObject();
        event.put("text", text);
        executeOnMainThread(() -> notifyListeners("token", event));
    }

    private JSObject statusObject() {
        JSObject status = new JSObject();
        boolean modelExists = modelFile != null && modelFile.isFile() && modelFile.length() > 0;
        status.put("engineAvailable", NATIVE_ENGINE_AVAILABLE);
        status.put("modelImported", modelExists);
        status.put("modelName", modelExists
            ? preferences.getString(MODEL_NAME_KEY, MODEL_FILE_NAME)
            : "");
        status.put("loaded", loaded);
        status.put("busy", busy);
        status.put("performance", preferences.getString(PERFORMANCE_KEY, "balanced"));
        status.put("threads", getThreadCount());
        status.put("maxTokens", getTokenLimit());
        return status;
    }

    private int getThreadCount() {
        String mode = preferences == null ? "balanced" : preferences.getString(PERFORMANCE_KEY, "balanced");
        if ("battery".equals(mode)) return 2;
        if ("performance".equals(mode)) return 4;
        return 3;
    }

    private int getTokenLimit() {
        String mode = preferences == null ? "balanced" : preferences.getString(PERFORMANCE_KEY, "balanced");
        if ("battery".equals(mode)) return 64;
        if ("performance".equals(mode)) return 192;
        return 128;
    }

    private synchronized boolean beginWork() {
        if (busy || destroyed) return false;
        busy = true;
        return true;
    }

    private synchronized void finishWork() {
        busy = false;
    }

    private void scheduleIdleUnload(long delayMillis) {
        mainHandler.removeCallbacks(idleUnload);
        mainHandler.postDelayed(idleUnload, delayMillis);
    }

    private void emitImportProgress(long copied, long total) {
        JSObject progress = new JSObject();
        progress.put("copiedBytes", copied);
        progress.put("totalBytes", total);
        executeOnMainThread(() -> notifyListeners("modelImportProgress", progress));
    }

    private String getDisplayName(Uri uri) {
        String name = null;
        try (Cursor cursor = getContext().getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) name = cursor.getString(column);
            }
        } catch (Exception ignored) {
            // Providers are allowed to omit metadata; the GGUF header is still checked.
        }
        if (name == null || name.trim().isEmpty()) name = "Imported GGUF model";
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        return name.substring(0, Math.min(name.length(), 120));
    }

    private long getContentSize(Uri uri) {
        try (Cursor cursor = getContext().getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (column >= 0 && !cursor.isNull(column)) return cursor.getLong(column);
            }
        } catch (Exception ignored) {
            // Some document providers do not expose a size before reading.
        }
        return -1L;
    }

    private String safeText(String value, int maxLength) {
        if (value == null) return "";
        String result = value
            .replace("<|im_start|>", "")
            .replace("<|im_end|>", "")
            .replace("<|endoftext|>", "")
            .trim();
        return result.substring(0, Math.min(result.length(), maxLength));
    }

    private String safeMessage(Exception error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.trim().isEmpty()) return "Please try a smaller compatible GGUF model.";
        return message;
    }

    private void executeOnMainThread(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            mainHandler.post(action);
        }
    }

    private void resolveOnMainThread(PluginCall call, JSObject result) {
        executeOnMainThread(() -> call.resolve(result));
    }

    private void rejectOnMainThread(PluginCall call, String message, String code) {
        executeOnMainThread(() -> call.reject(message, code));
    }

    private void notifyStatusChanged() {
        executeOnMainThread(() -> notifyListeners("status", statusObject()));
    }

    @Override
    protected void handleOnStop() {
        if (NATIVE_ENGINE_AVAILABLE && generating) nativeStop();
        mainHandler.removeCallbacks(idleUnload);
        scheduleIdleUnload(30_000L);
    }

    @Override
    protected void handleOnDestroy() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        if (NATIVE_ENGINE_AVAILABLE && generating) nativeStop();
        try {
            worker.execute(() -> {
                if (NATIVE_ENGINE_AVAILABLE) nativeUnload();
                loaded = false;
            });
            worker.shutdown();
        } catch (RuntimeException ignored) {
            // The worker may already be shutting down.
        }
    }
}
