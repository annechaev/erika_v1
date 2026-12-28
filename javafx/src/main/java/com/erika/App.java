package com.erika;

import com.erika.ai.AiConfig;
import com.erika.services.SessionService;
import com.erika.services.TtsService;
import com.erika.stt.SadoClient;
import com.erika.stt.SttEngine;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * JavaFX controller only: builds the UI, starts/stops the dialogue session
 * via {@link SessionService} and reflects its state through listener
 * callbacks (marshaled to the UI thread with {@link Platform#runLater()}).
 * No session/VAD/Vosk/AI/TTS logic lives here.
 */
public final class App extends Application {
    private final TtsService tts = new TtsService();
    private final SessionService session = new SessionService(new SessionService.Listener() {
        @Override public void onStatus(String s) { Platform.runLater(() -> status.setText(s)); }
        @Override public void onLiveText(String t) { Platform.runLater(() -> live.setText(t)); }
        @Override public void onLog(String s) { Platform.runLater(() -> log.appendText(s + "\n")); }
        @Override public void onSessionEnded(boolean stopped) {
            Platform.runLater(() -> talkBtn.setText("Говорить"));
        }
    });

    private Label status = new Label("Готово");
    private Label aiStatus = new Label("AI (local): checking…");
    private Label ttsStatus = new Label("TTS: checking…");
    private Label sadoStatus = new Label("Sado: checking…");
    private Label live = new Label("");
    private TextArea log = new TextArea();
    private Button talkBtn = new Button("Говорить");
    private final ComboBox<SttEngine> engineBox = new ComboBox<>();

    @Override
    public void start(Stage stage) {
        talkBtn.setPrefWidth(180);
        talkBtn.setOnAction(e -> onTalk());
        live.setWrapText(true);
        live.setMinHeight(24);
        log.setEditable(false);
        log.setPrefRowCount(12);

        engineBox.getItems().setAll(SttEngine.values());
        engineBox.setValue(session.sttEngine());
        engineBox.setOnAction(e -> session.setSttEngine(engineBox.getValue()));
        VBox root = new VBox(10, status, aiStatus, ttsStatus, sadoStatus, engineBox, talkBtn, live, log);
        root.setPadding(new Insets(16));
        stage.setTitle("Erika — voice assistant (MVP)");
        stage.setScene(new Scene(root, 520, 460));
        stage.setOnCloseRequest(e -> { session.stop(); session.close(); Platform.exit(); });
        stage.show();

        Runtime.getRuntime().addShutdownHook(new Thread(session::close)); // Ctrl+C / kill
        Thread ttsPing = new Thread(() -> {
            boolean ok = tts.ping();
            Platform.runLater(() -> ttsStatus.setText(ok
                    ? "TTS: connected (" + Config.ttsHost() + ":" + Config.ttsPort() + ")"
                    : "TTS: server unavailable — start it with `docker compose up --build` (or python ../python/tts_server.py), address: " + Config.ttsUrl()));
        }, "tts-ping");
        ttsPing.setDaemon(true);
        ttsPing.start();
        Thread aiPing = new Thread(() -> {
            boolean ok = AiConfig.ping();
            Platform.runLater(() -> aiStatus.setText(ok
                    ? "AI (local): connected (" + Config.aiUrl() + ")"
                    : "AI (local): server unavailable — address: " + Config.aiUrl()));
        }, "ai-ping");
        aiPing.setDaemon(true);
        aiPing.start();
        Thread sadoPing = new Thread(() -> {
            boolean ok = SadoClient.ping();
            Platform.runLater(() -> sadoStatus.setText(ok
                    ? "Sado: connected (" + Config.sadoUrl() + ")"
                    : "Sado: server unavailable — start it with `docker compose up -d sado-stt`, address: " + Config.sadoUrl()));
        }, "sado-ping");
        sadoPing.setDaemon(true);
        sadoPing.start();
        if (session.sttEngine() == SttEngine.vosk && !Config.modelExists()) {
            log.appendText("Vosk model not found: " + Config.modelPath() + "\nRun scripts\\download-model.ps1\n");
        }
    }

    private void onTalk() {
        if (session.isActive()) {
            session.stop();
            return;
        }
        if (session.start()) {
            talkBtn.setText("Завершить");
        }
    }

    public static void main(String[] args) { launch(args); }
}
