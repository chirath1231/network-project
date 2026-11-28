package com.relieflink.member3_coordinator;
// OWNER: MEMBER 3 - Coordinator Console & Secure Actions (TLS/JSSE)

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * JSSE setup for the coordinator's TLS endpoint (Member 3).
 *
 * The server uses a PKCS12 keystore with a self-signed certificate. Clients trust ONLY
 * that certificate through a separate truststore. Both files live in ./certs and are
 * generated automatically with the JDK's keytool if they are missing.
 *
 * Demo-only credentials: password "relieflink". Do not reuse for anything real.
 */
public final class TlsConfig {

    public static final String KEYSTORE =
            System.getProperty("relieflink.keystore", "certs/server-keystore.p12");
    public static final String TRUSTSTORE =
            System.getProperty("relieflink.truststore", "certs/client-truststore.p12");
    private static final char[] PASSWORD =
            System.getProperty("relieflink.storePassword", "relieflink").toCharArray();
    public static final String[] PROTOCOLS = {"TLSv1.3", "TLSv1.2"};

    private TlsConfig() {
    }

    public static SSLContext serverContext() throws Exception {
        ensureKeystores();
        KeyStore ks = load(KEYSTORE);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, PASSWORD);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    public static SSLContext clientContext() throws Exception {
        if (!new File(TRUSTSTORE).exists()) {
            throw new IOException("Truststore not found: " + new File(TRUSTSTORE).getAbsolutePath()
                    + "\nCopy the certs folder from the server machine (or start the server once on this machine).");
        }
        KeyStore ts = load(TRUSTSTORE);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ts);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }

    private static KeyStore load(String path) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(path)) {
            ks.load(in, PASSWORD);
        }
        return ks;
    }

    /** Generates the keystore + truststore with keytool when they do not exist yet. */
    public static synchronized void ensureKeystores() throws Exception {
        File ks = new File(KEYSTORE);
        File ts = new File(TRUSTSTORE);
        if (ks.exists() && ts.exists()) {
            return;
        }
        System.out.println("[TLS] Generating demo keystore and truststore with keytool ...");
        if (ks.getParentFile() != null) {
            ks.getParentFile().mkdirs();
        }
        Files.deleteIfExists(ks.toPath());
        Files.deleteIfExists(ts.toPath());
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        String pw = new String(PASSWORD);
        Path cert = Files.createTempFile("relieflink", ".cer");
        try {
            run(keytool, "-genkeypair", "-alias", "relieflink", "-keyalg", "RSA", "-keysize", "2048",
                    "-validity", "3650", "-storetype", "PKCS12", "-keystore", KEYSTORE,
                    "-storepass", pw, "-keypass", pw,
                    "-dname", "CN=relieflink-server, OU=ReliefLink, O=University Project, C=LK",
                    "-ext", "SAN=dns:localhost,ip:127.0.0.1");
            run(keytool, "-exportcert", "-alias", "relieflink", "-keystore", KEYSTORE,
                    "-storepass", pw, "-file", cert.toString());
            run(keytool, "-importcert", "-noprompt", "-alias", "relieflink-server", "-file", cert.toString(),
                    "-storetype", "PKCS12", "-keystore", TRUSTSTORE, "-storepass", pw);
        } finally {
            Files.deleteIfExists(cert);
        }
        System.out.println("[TLS] Created " + ks.getAbsolutePath() + " and " + ts.getAbsolutePath());
    }

    private static void run(String... cmd) throws Exception {
        List<String> args = new ArrayList<>(List.of(cmd));
        Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0) {
            throw new IOException("keytool failed: " + output);
        }
    }
}
