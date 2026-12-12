package dev.xave.reader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.widget.Toast;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import org.json.JSONObject;

public final class Narration extends Service {
    static volatile String playing;
    static MediaController controller;
    private static final String CHANNEL = "reading";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextToSpeech engine;
    private String name, text;
    private int offset, run;
    private AudioFocusRequest focus;
    private MediaSession session;

    static void play(Context context, File article, int offset) {
        context.startForegroundService(new Intent(context, Narration.class)
            .putExtra("article", article.getName()).putExtra("offset", offset));
    }

    static void pause(Context context) {
        context.stopService(new Intent(context, Narration.class));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !intent.hasExtra("article")) { stopSelf(); return START_NOT_STICKY; }
        release();
        name = intent.getStringExtra("article");
        playing = name;
        offset = intent.getIntExtra("offset", 0);
        int token = run;
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "Reading aloud", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "Xave");
        controller = session.getController();
        MainActivity.routeMediaKeys();
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPause() { stopSelf(startId); }
            @Override public void onStop() { stopSelf(startId); }
        });
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP)
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build());
        startForeground(21, notification("Opening article…"));
        String fileName = name;
        new Thread(() -> {
            try {
                File file = new File(new File(getFilesDir(), "library"), fileName);
                JSONObject article = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                String body = Passages.text(article);
                ui.post(() -> {
                    if (token != run) return;
                    text = body;
                    String title = article.optString("title", "Xave");
                    session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build());
                    startForeground(21, notification(title));
                    engine = new TextToSpeech(this, status -> ui.post(() -> {
                        if (token == run) ready(status);
                    }));
                });
            } catch (Exception e) { ui.post(() -> { if (token == run) failed("Couldn't open this article."); }); }
        }).start();
        return START_NOT_STICKY;
    }

    private Notification notification(String title) {
        PendingIntent pause = PendingIntent.getService(this, 0, new Intent(this, Narration.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
            .setAction("dev.xave.reader.LISTEN").putExtra("article", name),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setContentTitle(title).setContentText("Reading aloud")
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0))
            .setSmallIcon(android.R.drawable.ic_media_play).setOngoing(true).setContentIntent(open)
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause, "Pause", pause).build()).build();
    }

    private void ready(int status) {
        Voice chosen = null;
        if (status == TextToSpeech.SUCCESS && engine.getVoices() != null) {
            Locale language = Locale.getDefault();
            for (Voice voice : engine.getVoices()) {
                if (voice.isNetworkConnectionRequired() || !language.getLanguage().equals(voice.getLocale().getLanguage())
                        || voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                if (chosen == null || language.equals(voice.getLocale())) chosen = voice;
                if (language.equals(voice.getLocale())) break;
            }
        }
        if (chosen == null || engine.setVoice(chosen) != TextToSpeech.SUCCESS) {
            failed("Install an offline voice for your device language in Android's text-to-speech settings.");
            return;
        }
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(change -> { if (change < 0) stopSelf(); }).build();
        if (getSystemService(AudioManager.class).requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            failed("Another app is using audio. Try again when it's finished.");
            return;
        }
        engine.setAudioAttributes(attrs);
        session.setActive(true);
        int token = run;
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) {
                ui.post(() -> { if (run == token) { offset = Integer.parseInt(id); speak(); } });
            }
            @Override public void onError(String id) {
                ui.post(() -> { if (run == token) failed("The offline voice couldn't read this passage."); });
            }
        });
        speak();
    }

    private void speak() {
        offset = Passages.skipSpace(text, offset);
        boolean done = offset >= text.length();
        SharedPreferences prefs = MainActivity.readingPreferences(this);
        prefs.edit().putFloat("position:" + name, done ? 1f : (float)offset / text.length()).apply();
        if (done) { stopSelf(); return; }
        MainActivity.narrationChanged(name, offset, true);
        int end = Passages.end(text, offset);
        if (engine.speak(text.substring(offset, end), TextToSpeech.QUEUE_FLUSH, null, String.valueOf(end)) == TextToSpeech.ERROR)
            failed("The offline voice couldn't start.");
    }

    private void failed(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        stopSelf();
    }

    private void release() {
        run++;
        if (engine != null) { engine.stop(); engine.shutdown(); engine = null; }
        if (session != null) {
            controller = null;
            MainActivity.routeMediaKeys();
            session.release();
            session = null;
        }
        if (focus != null) { getSystemService(AudioManager.class).abandonAudioFocusRequest(focus); focus = null; }
        playing = null;
        if (name != null) MainActivity.narrationChanged(name, offset, false);
    }

    @Override public void onDestroy() { release(); super.onDestroy(); }
}
