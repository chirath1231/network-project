package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Audit log written with an NIO {@link FileChannel} (optional item in Member 4's plan).
 * Every server log line goes to the console and to logs/relieflink-server.log.
 */
public class EventLog implements Closeable {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private final Path file;
    private FileChannel channel;
    private boolean closed;

    public EventLog(Path file) throws IOException {
        this.file = file;
        Files.createDirectories(file.toAbsolutePath().getParent());
        channel = open();
    }

    private FileChannel open() throws IOException {
        return FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
    }

    public synchronized void log(String text) {
        String line = "[" + LocalDateTime.now().format(TS) + "] [" + Thread.currentThread().getName() + "] " + text;
        System.out.println(line);
        if (closed) {
            return;
        }
        byte[] bytes = (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
        try {
            write(bytes);
        } catch (IOException e) {
            // FileChannel is interruptible: an interrupted writer thread closes the channel
            // for everyone (ClosedByInterruptException). Reopen once and retry.
            boolean interrupted = Thread.interrupted();
            try {
                channel = open();
                write(bytes);
            } catch (IOException again) {
                System.err.println("log write failed: " + again);
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void write(byte[] bytes) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        while (buf.hasRemaining()) {
            channel.write(buf);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        closed = true;
        channel.close();
    }
}
