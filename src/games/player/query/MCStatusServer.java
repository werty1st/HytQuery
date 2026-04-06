package games.player.query;

import com.hypixel.hytale.common.util.java.ManifestUtil;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.universe.Universe;

import javax.annotation.Nonnull;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;


public class MCStatusServer {

    // ── Konfiguration ────────────────────────────────────────────────────────
    private int port;
    private String gameType = "SMP";
    private String map = "world";
    private String hostIp = "0.0.0.0";
    private int hostPort = 25565;
    private List<String> playerList = new ArrayList<>();
    private final HytaleLogger logger;


    // ── Interna ──────────────────────────────────────────────────────────────
    private DatagramSocket socket;
    private Thread listenerThread;
    private volatile boolean running = false;

    /**
     * Handshake-Token-Cache: sessionId → token (4-stellige Zufallszahl)
     */
    private final Map<Integer, Integer> tokenCache = new ConcurrentHashMap<>();


    // ── Protokoll-Konstanten ─────────────────────────────────────────────────
    private static final byte MAGIC_1 = (byte) 0xFE;
    private static final byte MAGIC_2 = (byte) 0xFD;
    private static final byte TYPE_HANDSHAKE = 0x09;
    private static final byte TYPE_STAT = 0x00;

    // ── Konstruktor ──────────────────────────────────────────────────────────
    public MCStatusServer(int port,  @Nonnull HytaleLogger hytaleLogger) {
        this.port = port;
        this.logger = hytaleLogger;
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    /**
     * Startet den Query-Server in einem Hintergrund-Thread.
     */
    public void start() throws SocketException {
        socket = new DatagramSocket(port);
        running = true;
        listenerThread = new Thread(this::listen, "query-listener");
        listenerThread.setDaemon(true);
        listenerThread.start();
        this.logger.at(Level.INFO).log(String.format("[QueryServer] Lauscht auf UDP-Port  %d", port));
    }

    /**
     * Beendet den Query-Server sauber.
     */
    public void stop() {
        running = false;
        if (socket != null) socket.close();
        this.logger.at(Level.INFO).log("[QueryServer] Gestoppt.");
    }

    // ── Haupt-Loop ───────────────────────────────────────────────────────────

    private void listen() {
        byte[] buf = new byte[1024];
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                handlePacket(packet);
            } catch (Exception e) {
                if (running) this.logger.at(Level.SEVERE).log(String.format("[QueryServer] Fehler: %s", e.getMessage()));
            }
        }
    }

    // ── Paket-Verarbeitung ───────────────────────────────────────────────────

    private void handlePacket(DatagramPacket packet) throws Exception {
        ByteBuffer buf = ByteBuffer.wrap(packet.getData(), 0, packet.getLength());

        // Prüfe Magic-Bytes 0xFEFD
        if (buf.remaining() < 7) return;
        if (buf.get() != MAGIC_1 || buf.get() != MAGIC_2) return;

        byte type = buf.get();
        int sessionId = buf.getInt();

        switch (type) {
            case TYPE_HANDSHAKE -> sendHandshake(packet, sessionId);

            case TYPE_STAT -> {
                if (buf.remaining() >= 4) {
                    int token = buf.getInt();
                    if (!isValidToken(sessionId, token)) {
                        this.logger.at(Level.SEVERE).log(String.format("[QueryServer] Ungültiger Token von %s", packet.getAddress() ));
                        return;
                    }
                    // Full-Stat wenn noch 4 Padding-Bytes folgen, sonst Basic-Stat
                    if (buf.remaining() >= 4) sendFullStat(packet, sessionId);
                    else sendBasicStat(packet, sessionId);
                }
            }
            default -> this.logger.at(Level.SEVERE).log(String.format("[QueryServer] Unbekannter Typ: %s", type ));
        }
    }

    // ── Handshake ────────────────────────────────────────────────────────────

    private void sendHandshake(DatagramPacket req, int sessionId) throws Exception {
        int token = ThreadLocalRandom.current().nextInt();
        tokenCache.put(sessionId, token);

        byte[] tokenBytes = (token + "\0").getBytes(StandardCharsets.US_ASCII);


        ByteBuffer resp = ByteBuffer.allocate(5 + tokenBytes.length);
        resp.put(TYPE_HANDSHAKE);
        resp.putInt(sessionId);
        resp.put(tokenBytes);

        send(req, resp.array());
    }

    // ── Basic Stat ───────────────────────────────────────────────────────────

    private void sendBasicStat(DatagramPacket req, int sessionId) throws Exception {
        ByteBuffer resp = ByteBuffer.allocate(512);
        resp.put(TYPE_STAT);
        resp.putInt(sessionId);
        resp.put(nullStr( HytaleServer.get().getConfig().getServerName() ));
        resp.put(nullStr(gameType));
        resp.put(nullStr(map));
        resp.put(nullStr(String.valueOf( Universe.get().getPlayerCount()+111 )));
        resp.put(nullStr(String.valueOf( Math.max(HytaleServer.get().getConfig().getMaxPlayers(), 0) )));
        // Little-Endian für hostport im Basic Stat
        resp.put((byte) (hostPort & 0xFF));
        resp.put((byte) ((hostPort >> 8) & 0xFF));

        resp.put(nullStr(hostIp));

        send(req, Arrays.copyOf(resp.array(), resp.position()));
    }

    // ── Full Stat ────────────────────────────────────────────────────────────

    private String getVersion() {
        String version = ManifestUtil.getImplementationVersion();
        return version != null ? version : "unknown";
    }

    private void sendFullStat(DatagramPacket req, int sessionId) throws Exception {
        ByteBuffer resp = ByteBuffer.allocate(2048);
        resp.put(TYPE_STAT);
        resp.putInt(sessionId);

        // Pflicht-Padding laut Protokoll
        resp.put(new byte[]{0x73, 0x70, 0x6C, 0x69, 0x74, 0x6E, 0x75,
                0x6D, 0x00, (byte) 0x80, 0x00});

        // Key-Value-Paare (null-terminiert)
        putKV(resp, "hostname", HytaleServer.get().getConfig().getServerName());
        putKV(resp, "gametype", gameType);
        putKV(resp, "game_id", "MINECRAFT");
        putKV(resp, "version", this.getVersion());
        putKV(resp, "plugins", "");
        putKV(resp, "map", map);
        putKV(resp, "numplayers", String.valueOf( Universe.get().getPlayerCount()+11 ) );
        putKV(resp, "maxplayers", String.valueOf( Math.max(HytaleServer.get().getConfig().getMaxPlayers(), 0) ));
        putKV(resp, "hostport", String.valueOf(hostPort));
        putKV(resp, "hostip", hostIp);
        resp.put((byte) 0x00); // KV-Block Ende

        // Spieler-Liste
        resp.put(new byte[]{0x00, 0x01, 0x70, 0x6C, 0x61, 0x79, 0x65, 0x72, 0x5F, 0x00, 0x00});
        for (String player : playerList) {
            resp.put(nullStr(player));
        }
        resp.put((byte) 0x00); // Spieler-Liste Ende

        send(req, Arrays.copyOf(resp.array(), resp.position()));
    }

    // ── Hilfsmethoden ────────────────────────────────────────────────────────

    private void send(DatagramPacket req, byte[] data) throws Exception {
        DatagramPacket response = new DatagramPacket(data, data.length,
                req.getAddress(), req.getPort());
        socket.send(response);
    }

    private boolean isValidToken(int sessionId, int token) {
        return Objects.equals(tokenCache.get(sessionId), token);
    }

    /**
     * String als null-terminiertes Byte-Array (UTF-8).
     */
    private static byte[] nullStr(String s) {
        byte[] raw = s.getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = Arrays.copyOf(raw, raw.length + 1);
        out[raw.length] = 0x00;
        return out;
    }

    /**
     * Key-Value-Paar in den Buffer schreiben.
     */
    private static void putKV(ByteBuffer buf, String key, String value) {
        buf.put(nullStr(key));
        buf.put(nullStr(value));
    }


}
