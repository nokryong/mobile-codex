package dev.mobilecodex.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import static dev.mobilecodex.app.core.Texts.t;

/** Android recognizer for input; a non-network system voice reads the Codex result literally. */
final class DeviceLiveSpeech implements AutoCloseable {
    interface Listener {
        void transcript(String text);
        void state(String phase, String error);
    }

    private final Context context;
    private final Locale locale;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private TextToSpeech speaker;
    private boolean closed, ready, muted, waitingForResult;
    private String utterance = "";

    DeviceLiveSpeech(Context context, String language, Listener listener) {
        this.context = context;
        this.listener = listener;
        Locale preferred = AppLanguage.locale(context);
        locale = switch (language) {
            case "ko" -> Locale.KOREAN;
            case "en" -> "en".equals(preferred.getLanguage()) ? preferred : Locale.ENGLISH;
            default -> preferred;
        };
    }

    void start() {
        speaker = new TextToSpeech(context, status -> main.post(() -> initializeSpeaker(status)));
    }

    private void initializeSpeaker(int status) {
        if (closed) return;
        Set<Voice> voices = status == TextToSpeech.SUCCESS ? speaker.getVoices() : null;
        if (voices != null) {
            List<Voice> candidates = voices.stream()
                .filter(v -> !v.isNetworkConnectionRequired() && locale.getLanguage().equals(v.getLocale().getLanguage()))
                .filter(v -> !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
                .sorted(Comparator.comparing((Voice v) -> !v.getLocale().equals(locale))
                    .thenComparing(Comparator.comparingInt(Voice::getQuality).reversed()).thenComparing(Voice::getName))
                .collect(java.util.stream.Collectors.toList());
            for (Voice candidate : candidates) {
                if (speaker.setVoice(candidate) == TextToSpeech.SUCCESS) {
                    ready = true;
                    break;
                }
            }
        }
        if (!ready) {
            listener.state("unavailable", t("이 언어에 사용할 오프라인 음성이 없습니다."));
            return;
        }
        // The speech engine runs in a separate process and uses the system media route.
        speaker.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        speaker.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { main.post(() -> finishSpeech(id, "")); }
            @Override public void onError(String id) { main.post(() -> finishSpeech(id, t("기기에서 답변을 읽지 못했습니다."))); }
        });
        if (muted) listener.state("ready", "");
        else listen();
    }

    void listen() {
        if (closed || !ready || muted || waitingForResult || !utterance.isEmpty() || recognizer != null) return;
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.state("ready", t("기기의 음성 인식 서비스를 사용할 수 없습니다. 설정에서 활성화해 주세요."));
            return;
        }
        try {
            SpeechRecognizer session = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer = session;
            session.setRecognitionListener(new RecognitionListener() {
                private boolean current() { return !closed && recognizer == session; }
                @Override public void onReadyForSpeech(Bundle params) { if (current()) listener.state("listening", ""); }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rms) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { if (current()) listener.state("transcribing", ""); }
                @Override public void onError(int error) {
                    if (!current()) return;
                    releaseRecognizer();
                    listener.state("ready", InlineDictation.errorMessage(error));
                }
                @Override public void onResults(Bundle results) {
                    if (!current()) return;
                    String text = InlineDictation.resultText(results);
                    if (text.isBlank()) {
                        releaseRecognizer();
                        listener.state("ready", InlineDictation.errorMessage(SpeechRecognizer.ERROR_NO_MATCH));
                        return;
                    }
                    listener.transcript(text);
                }
                @Override public void onPartialResults(Bundle results) { }
                @Override public void onEvent(int type, Bundle data) { }
            });
            listener.state("listening", "");
            session.startListening(VoiceInputActivity.recognitionIntent(locale)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false));
        } catch (RuntimeException error) {
            releaseRecognizer();
            listener.state("ready", InlineDictation.errorMessage(SpeechRecognizer.ERROR_CLIENT));
        }
    }

    void beginRequest() {
        if (closed) throw new IllegalStateException(t("음성 연결이 종료되었습니다."));
        if (!ready) throw new IllegalStateException(t("이 언어에 사용할 오프라인 음성이 없습니다."));
        if (waitingForResult || !utterance.isEmpty())
            throw new IllegalStateException(t("현재 Codex 작업이 끝난 뒤 다시 말씀해 주세요."));
        releaseRecognizer();
        waitingForResult = true;
        listener.state("working", "");
    }

    void speak(String text) {
        releaseRecognizer();
        waitingForResult = false;
        if (!ready) { listener.state("ready", t("이 언어에 사용할 오프라인 음성이 없습니다.")); return; }
        utterance = java.util.UUID.randomUUID().toString();
        listener.state("speaking", "");
        int limit = TextToSpeech.getMaxSpeechInputLength();
        String spoken = text.length() <= limit ? text : text.substring(0, limit - 80) + " " + t("전체 답변은 채팅에서 확인해 주세요.");
        if (speaker.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, utterance) == TextToSpeech.ERROR)
            finishSpeech(utterance, t("기기에서 답변을 읽지 못했습니다."));
    }

    private void finishSpeech(String id, String error) {
        if (closed || !id.equals(utterance)) return;
        utterance = "";
        listener.state("ready", error);
        if (error.isEmpty()) main.postDelayed(this::listen, 350);
    }

    void requestFailed(String error) { waitingForResult = false; listener.state("ready", error); }

    void mute(boolean value) {
        muted = value;
        if (value) {
            if (recognizer != null) {
                releaseRecognizer();
                listener.state("ready", "");
            }
        }
        else listen();
    }

    private void releaseRecognizer() {
        SpeechRecognizer old = recognizer;
        recognizer = null;
        if (old != null) old.destroy();
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        releaseRecognizer();
        if (speaker != null) speaker.shutdown();
        speaker = null;
    }
}
