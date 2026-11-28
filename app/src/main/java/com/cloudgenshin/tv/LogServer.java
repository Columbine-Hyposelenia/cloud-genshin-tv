package com.cloudgenshin.tv;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;

public final class LogServer {
    public interface Source {
        String report();

        String events();
    }

    private static final int[] PORTS = {8080, 8081, 8082, 8083};

    private static LogServer sInstance;

    private final Source mSource;
    private ServerSocket mSocket;
    private Thread mThread;
    private volatile boolean mRunning;
    private int mPort;
    private String mLastError;

    private LogServer(Source source) {
        mSource = source;
    }

    public static synchronized LogServer get(Source source) {
        if (sInstance == null) {
            sInstance = new LogServer(source);
        }
        return sInstance;
    }

    public boolean start() {
        if (mRunning) {
            return true;
        }
        mLastError = null;
        for (int port : PORTS) {
            try {
                mSocket = new ServerSocket(port);
                mPort = port;
                break;
            } catch (Exception e) {
                mSocket = null;
                mLastError = e.getMessage();
            }
        }
        if (mSocket == null) {
            return false;
        }
        try {
            mSocket.setSoTimeout(500);
        } catch (Exception ignored) {
        }
        mRunning = true;
        mThread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "log-server");
        mThread.start();
        return true;
    }

    public void stop() {
        mRunning = false;
        ServerSocket socket = mSocket;
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        mSocket = null;
    }

    public boolean isRunning() {
        return mRunning;
    }

    public int port() {
        return mPort;
    }

    public String lastError() {
        return mLastError;
    }

    public String address() {
        String ip = lanIp();
        if (ip == null) {
            return "port " + mPort + " (no LAN ip)";
        }
        return "http://" + ip + ":" + mPort + "/";
    }

    private void loop() {
        while (mRunning) {
            Socket client;
            try {
                client = mSocket.accept();
            } catch (Exception e) {
                continue;
            }
            try {
                handle(client);
            } catch (Exception ignored) {
            } finally {
                try {
                    client.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void handle(Socket client) {
        int status = 200;
        String body;
        String contentType = "text/plain; charset=utf-8";
        String downloadName = null;
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    client.getInputStream()));
            String requestLine = reader.readLine();
            String path = "/";
            if (requestLine != null) {
                String[] parts = requestLine.split(" ");
                if (parts.length >= 2) {
                    path = parts[1];
                }
            }
            String headerLine;
            while ((headerLine = reader.readLine()) != null && headerLine.length() > 0) {
            }
            int query = path.indexOf('?');
            if (query >= 0) {
                path = path.substring(0, query);
            }

            if (path.equals("/")) {
                body = buildHtml(safeReport(), safeEvents());
                contentType = "text/html; charset=utf-8";
            } else if (path.equals("/events.txt")) {
                body = safeEvents();
                downloadName = stampName("cloudgenshin-events", ".log");
            } else if (path.equals("/report.txt")) {
                body = safeReport();
                downloadName = stampName("cloudgenshin-report", ".txt");
            } else if (path.equals("/diagnostics.txt")) {
                body = safeReport() + "\n\n=== EVENT LOG ===\n" + safeEvents();
                downloadName = stampName("cloudgenshin-diagnostics", ".txt");
            } else if (path.startsWith("/events")) {
                body = safeEvents();
            } else {
                body = safeReport();
            }
        } catch (Throwable t) {
            status = 500;
            body = "request failed: " + t.getClass().getName() + ": " + t.getMessage();
            contentType = "text/plain; charset=utf-8";
        }
        writeResponse(client, status, contentType, downloadName, body);
    }

    private String safeReport() {
        try {
            return mSource.report();
        } catch (Throwable t) {
            return "report failed: " + t.getClass().getName() + ": " + t.getMessage();
        }
    }

    private String safeEvents() {
        try {
            return mSource.events();
        } catch (Throwable t) {
            return "events failed: " + t.getClass().getName() + ": " + t.getMessage();
        }
    }

    private void writeResponse(Socket client, int status, String contentType,
            String downloadName, String body) {
        try {
            byte[] data = body.getBytes("UTF-8");
            OutputStream out = client.getOutputStream();
            String statusText = status == 200 ? "200 OK" : "500 Internal Server Error";
            StringBuilder header = new StringBuilder();
            header.append("HTTP/1.0 ").append(statusText).append("\r\n")
                    .append("Content-Type: ").append(contentType).append("\r\n")
                    .append("Content-Length: ").append(data.length).append("\r\n");
            if (downloadName != null) {
                header.append("Content-Disposition: attachment; filename=\"")
                        .append(downloadName).append("\"\r\n");
            }
            header.append("Connection: close\r\n\r\n");
            out.write(header.toString().getBytes("UTF-8"));
            out.write(data);
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private String buildHtml(String report, String events) {
        String preview = events;
        String note = "";
        if (events.length() > 20000) {
            preview = events.substring(events.length() - 20000);
            note = "\n\n[preview: last 20000 chars, download the full .log via the button above]\n";
        }
        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html><head><meta charset=\"utf-8\">")
                .append("<title>cloud genshin diag</title><style>")
                .append("body{background:#101826;color:#eaf0fb;font-family:monospace;margin:0;padding:20px}")
                .append(".btn{display:inline-block;background:#3d63b0;color:#fff;padding:10px 16px;margin:0 10px 16px 0;border-radius:8px;text-decoration:none}")
                .append("pre{background:#1b2740;padding:12px;border-radius:8px;white-space:pre-wrap;word-break:break-all}")
                .append("h2{color:#8fb0e6}")
                .append("</style></head><body>")
                .append("<h1>Diagnostics</h1>")
                .append("<a class=\"btn\" href=\"/diagnostics.txt\">Download all diagnostics (.txt)</a>")
                .append("<a class=\"btn\" href=\"/events.txt\">Download event log (.log)</a>")
                .append("<a class=\"btn\" href=\"/report.txt\">Download report (.txt)</a>")
                .append("<h2>Report</h2><pre>").append(escapeHtml(report)).append("</pre>")
                .append("<h2>Event preview").append(note.isEmpty() ? "" : " (truncated)")
                .append("</h2><pre>").append(note).append(escapeHtml(preview)).append("</pre>")
                .append("</body></html>");
        return html.toString();
    }

    private static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String stampName(String prefix, String suffix) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        return prefix + "-" + fmt.format(new Date()) + suffix;
    }

    private static String lanIp() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (networkInterface.isLoopback() || !networkInterface.isUp()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!address.isLoopbackAddress() && address.isSiteLocalAddress()
                            && address.getHostAddress().indexOf(':') < 0) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
        }
        return null;
    }
}
