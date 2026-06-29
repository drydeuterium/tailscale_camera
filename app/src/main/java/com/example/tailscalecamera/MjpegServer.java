package com.example.tailscalecamera;

import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class MjpegServer {
    interface Listener {
        void onServerMessage(String message);
    }

    private static final String TAG = "MjpegServer";
    private static final String BOUNDARY = "tailscale-camera-frame";

    private final int port;
    private final Listener listener;
    private final Object frameLock = new Object();
    private final ExecutorService acceptExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService clientExecutor = Executors.newCachedThreadPool();

    private volatile boolean running;
    private ServerSocket serverSocket;
    private byte[] latestFrame;
    private long latestFrameId;

    MjpegServer(int port, Listener listener) {
        this.port = port;
        this.listener = listener;
    }

    boolean isRunning() {
        return running;
    }

    void start() throws IOException {
        if (running) {
            return;
        }

        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress("0.0.0.0", port));
        running = true;

        acceptExecutor.execute(() -> {
            notify("配信サーバーを開始しました");
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    clientExecutor.execute(() -> handleClient(socket));
                } catch (IOException e) {
                    if (running) {
                        Log.w(TAG, "Accept failed", e);
                        notify("接続待ち受けでエラーが発生しました");
                    }
                }
            }
        });
    }

    void stop() {
        running = false;
        synchronized (frameLock) {
            frameLock.notifyAll();
        }

        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        notify("配信サーバーを停止しました");
    }

    void shutdown() {
        stop();
        acceptExecutor.shutdownNow();
        clientExecutor.shutdownNow();
    }

    void updateFrame(byte[] jpeg) {
        synchronized (frameLock) {
            latestFrame = jpeg;
            latestFrameId++;
            frameLock.notifyAll();
        }
    }

    private void handleClient(Socket socket) {
        try (Socket client = socket) {
            client.setTcpNoDelay(true);
            client.setSoTimeout(5000);
            String path = readPath(client);

            if ("/stream.mjpg".equals(path)) {
                writeStream(client.getOutputStream());
            } else {
                writeIndex(client.getOutputStream());
            }
        } catch (IOException e) {
            Log.d(TAG, "Client disconnected", e);
        }
    }

    private String readPath(Socket socket) throws IOException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String requestLine = reader.readLine();
        if (requestLine == null || requestLine.isEmpty()) {
            return "/";
        }

        String[] parts = requestLine.split(" ");
        while (true) {
            String line = reader.readLine();
            if (line == null || line.isEmpty()) {
                break;
            }
        }

        return parts.length >= 2 ? parts[1] : "/";
    }

    private void writeIndex(OutputStream outputStream) throws IOException {
        String body = "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>Tailscale Camera</title>"
                + "<style>body{margin:0;background:#111;color:#eee;font-family:sans-serif;}"
                + "main{min-height:100vh;display:grid;place-items:center;padding:16px;box-sizing:border-box;}"
                + "img{max-width:100%;max-height:92vh;background:#000;border-radius:6px;}"
                + "p{color:#aaa}</style></head><body><main>"
                + "<img src=\"/stream.mjpg\" alt=\"Camera stream\">"
                + "<p>Stream: /stream.mjpg</p>"
                + "</main></body></html>";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

        BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(outputStream, StandardCharsets.US_ASCII));
        writer.write("HTTP/1.1 200 OK\r\n");
        writer.write("Content-Type: text/html; charset=utf-8\r\n");
        writer.write("Content-Length: " + bytes.length + "\r\n");
        writer.write("Cache-Control: no-store\r\n");
        writer.write("Connection: close\r\n\r\n");
        writer.flush();
        outputStream.write(bytes);
        outputStream.flush();
    }

    private void writeStream(OutputStream outputStream) throws IOException {
        BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(outputStream, StandardCharsets.US_ASCII));
        writer.write("HTTP/1.1 200 OK\r\n");
        writer.write("Content-Type: multipart/x-mixed-replace; boundary=" + BOUNDARY + "\r\n");
        writer.write("Cache-Control: no-cache, no-store, max-age=0\r\n");
        writer.write("Pragma: no-cache\r\n");
        writer.write("Connection: close\r\n\r\n");
        writer.flush();

        long sentFrameId = -1;
        while (running) {
            Frame frame = waitForFrame(sentFrameId);
            if (frame == null) {
                continue;
            }
            sentFrameId = frame.id;

            writer.write(String.format(Locale.US,
                    "--%s\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n",
                    BOUNDARY,
                    frame.jpeg.length));
            writer.flush();
            outputStream.write(frame.jpeg);
            outputStream.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            outputStream.flush();
        }
    }

    private Frame waitForFrame(long previousFrameId) {
        synchronized (frameLock) {
            while (running && (latestFrame == null || latestFrameId == previousFrameId)) {
                try {
                    frameLock.wait(1000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }

            if (!running || latestFrame == null) {
                return null;
            }
            return new Frame(latestFrameId, latestFrame);
        }
    }

    private void notify(String message) {
        if (listener != null) {
            listener.onServerMessage(message);
        }
    }

    private static final class Frame {
        final long id;
        final byte[] jpeg;

        Frame(long id, byte[] jpeg) {
            this.id = id;
            this.jpeg = jpeg;
        }
    }
}
