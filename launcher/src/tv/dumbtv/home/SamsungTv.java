package tv.dumbtv.home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a Samsung smart TV on over the home network, for urgent notes sent while it's off.
 *
 * The stick can't do it the usual way: Fire OS only sends the HDMI "turn on" message for its own
 * remote and Alexa, and keeps that to its system apps. A Samsung TV, though, listens for remote
 * button presses on the network even in standby (its "remote control" WebSocket on port 8001),
 * and has a power-on key that never turns it off. So this sends that key, the way Samsung's own
 * phone app does.
 *
 * The TV is found automatically: the stick's network neighbours are asked for Samsung's API,
 * and the address that answers is remembered in home.conf (tv.samsung.ip), so no address lives in
 * the code. If that address stops answering (the router gave the TV a new one), it looks again.
 */
final class SamsungTv {
    private static final int PORT = 8001;
    private static final Handler ui = new Handler(Looper.getMainLooper());

    private SamsungTv() {
    }

    /**
     * Fire and forget, from a background thread: a Wake-on-LAN packet first (a TV in deep standby
     * has its Wi-Fi asleep and only listens for that), then the power-on key, retried for a while
     * as the TV's network comes up. The power-on key does nothing to a TV that's already on.
     */
    static void powerOn(Context c) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                Config cfg = Config.get(app);
                String ip = cfg.get("tv.samsung.ip", ""), mac = cfg.get("tv.samsung.mac", "");
                if (!mac.isEmpty()) wakeOnLan(ip, mac);
                long until = System.currentTimeMillis() + 16_000;
                boolean searched = false;
                while (System.currentTimeMillis() < until) {
                    if (!ip.isEmpty() && sendKey(ip, "KEY_POWERON")) return;
                    if (!searched) {
                        // The TV may have a new address; look once, then keep trying that one.
                        searched = true;
                        String found = discover(app);
                        if (found != null) ip = found;
                        mac = cfg.get("tv.samsung.mac", mac);
                        if (!mac.isEmpty()) wakeOnLan(ip, mac);
                    }
                    Thread.sleep(1500);
                }
                android.util.Log.w("dumbtv", "tv: no answer from the TV within 16 s");
            } catch (Throwable t) {
                android.util.Log.w("dumbtv", "tv: power on failed", t);
            }
        }, "tv-power").start();
    }

    /** Finds the TV ahead of time, so the first urgent note doesn't wait on a search. Blocking. */
    static void findIfNeeded(Context c) {
        Config cfg = Config.get(c);
        if (cfg.get("tv.samsung.ip", "").isEmpty() || cfg.get("tv.samsung.mac", "").isEmpty()) discover(c);
    }

    /** The standard magic packet: six 0xFF bytes, then the TV's Wi-Fi MAC sixteen times. */
    private static void wakeOnLan(String ip, String mac) {
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) {
            s.setBroadcast(true);
            String[] p = mac.split(":");
            if (p.length != 6) return;
            byte[] m = new byte[6];
            for (int i = 0; i < 6; i++) m[i] = (byte) Integer.parseInt(p[i], 16);
            byte[] pkt = new byte[6 + 16 * 6];
            for (int i = 0; i < 6; i++) pkt[i] = (byte) 0xFF;
            for (int i = 6; i < pkt.length; i++) pkt[i] = m[(i - 6) % 6];
            List<String> targets = new ArrayList<>();
            targets.add("255.255.255.255");
            if (!ip.isEmpty()) {
                targets.add(ip.substring(0, ip.lastIndexOf('.')) + ".255");
                targets.add(ip);
            }
            for (int round = 0; round < 3; round++) {
                for (String t : targets) {
                    for (int port : new int[] {9, 7}) {
                        s.send(new java.net.DatagramPacket(pkt, pkt.length, java.net.InetAddress.getByName(t), port));
                    }
                }
                Thread.sleep(200);
            }
            android.util.Log.i("dumbtv", "tv: sent wake-on-LAN");
        } catch (Exception e) {
            android.util.Log.w("dumbtv", "tv: wake-on-LAN failed: " + e);
        }
    }

    /** Asks each device the stick has seen on the network whether it is a Samsung TV. */
    private static String discover(Context c) {
        List<String> ips = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/net/arp"))) {
            r.readLine(); // header
            for (String line; (line = r.readLine()) != null; ) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 4 && !"00:00:00:00:00:00".equals(p[3])) ips.add(p[0]);
            }
        } catch (Exception ignored) {
            // no neighbour list: nothing to probe
        }
        for (String ip : ips) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL("http://" + ip + ":" + PORT + "/api/v2/").openConnection();
                conn.setConnectTimeout(700);
                conn.setReadTimeout(1200);
                if (conn.getResponseCode() != 200) continue;
                StringBuilder sb = new StringBuilder();
                try (InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[4096];
                    for (int n; (n = in.read(buf)) > 0; ) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
                JSONObject j = new JSONObject(sb.toString());
                String type = j.optString("type") + " " + j.optJSONObject("device");
                if (!type.contains("Samsung")) continue;
                android.util.Log.i("dumbtv", "tv: found a Samsung TV on the network");
                Config cfg = Config.get(c);
                JSONObject dev = j.optJSONObject("device");
                String mac = dev == null ? "" : dev.optString("wifiMac", "");
                ui.post(() -> {
                    cfg.set("tv.samsung.ip", ip);
                    if (!mac.isEmpty()) cfg.set("tv.samsung.mac", mac);
                });
                return ip;
            } catch (Exception ignored) {
                // not it
            }
        }
        android.util.Log.i("dumbtv", "tv: no Samsung TV found among " + ips.size() + " neighbours");
        return null;
    }

    /**
     * One button press over the TV's remote-control WebSocket: the handshake, one masked text
     * frame, a close. Written out by hand rather than adding a WebSocket library, since this
     * project keeps its build dependency-free and this is all it needs.
     */
    private static boolean sendKey(String ip, String key) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, PORT), 2000);
            s.setSoTimeout(4000);
            OutputStream out = s.getOutputStream();
            InputStream in = s.getInputStream();
            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            String name = Base64.encodeToString("dumbtv".getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            String req = "GET /api/v2/channels/samsung.remote.control?name=" + name + " HTTP/1.1\r\n"
                    + "Host: " + ip + ":" + PORT + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + Base64.encodeToString(nonce, Base64.NO_WRAP) + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.flush();
            String head = readHead(in);
            if (!head.startsWith("HTTP/1.1 101")) {
                android.util.Log.w("dumbtv", "tv: no WebSocket upgrade (" + head.split("\r\n")[0] + ")");
                return false;
            }
            String json = new JSONObject().put("method", "ms.remote.control").put("params", new JSONObject()
                    .put("Cmd", "Click").put("DataOfCmd", key).put("Option", "false")
                    .put("TypeOfRemote", "SendRemoteKey")).toString();
            out.write(frame(0x1, json.getBytes(StandardCharsets.UTF_8)));
            out.flush();
            Thread.sleep(500); // let the TV act on it before the close arrives
            out.write(frame(0x8, new byte[0]));
            out.flush();
            android.util.Log.i("dumbtv", "tv: sent " + key);
            return true;
        } catch (Exception e) {
            android.util.Log.w("dumbtv", "tv: could not reach the TV: " + e);
            return false;
        }
    }

    private static String readHead(InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            sb.append((char) b);
            if (sb.length() > 4 && sb.substring(sb.length() - 4).equals("\r\n\r\n")) break;
            if (sb.length() > 8192) break;
        }
        return sb.toString();
    }

    /** A client-to-server WebSocket frame (always masked, as the protocol requires). */
    private static byte[] frame(int opcode, byte[] payload) {
        int n = payload.length;
        int headLen = 2 + (n < 126 ? 0 : 2) + 4;
        byte[] f = new byte[headLen + n];
        f[0] = (byte) (0x80 | opcode);
        int i = 1;
        if (n < 126) {
            f[i++] = (byte) (0x80 | n);
        } else {
            f[i++] = (byte) (0x80 | 126);
            f[i++] = (byte) (n >> 8);
            f[i++] = (byte) n;
        }
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        System.arraycopy(mask, 0, f, i, 4);
        i += 4;
        for (int k = 0; k < n; k++) f[i + k] = (byte) (payload[k] ^ mask[k % 4]);
        return f;
    }
}
