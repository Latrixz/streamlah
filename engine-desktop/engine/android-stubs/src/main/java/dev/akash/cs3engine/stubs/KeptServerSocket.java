package dev.akash.cs3engine.stubs;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;

/**
 * Where the DEX converter sends the servers extensions open on the device (Eclipsia's, which its streams play
 * through). An iPhone takes a listening socket away from an app that was put to sleep: accept fails from then on
 * though nobody closed it. Extensions end their server's loop at that, and go on giving out its addresses, none of
 * which play till the app is started again. Here a new socket takes the same port and accept goes on, so the
 * addresses given before still work. Android and computers don't take them, and there this is a ServerSocket.
 */
public class KeptServerSocket extends ServerSocket {
    /** How often, and how long apart, the port is asked for again. */
    private static final int TRIES = 25;
    private static final long APART_MS = 400;

    private final Object lock = new Object();
    private volatile ServerSocket on;
    private volatile boolean closed;
    private volatile int backlog = 50;
    private volatile long reopened;

    public KeptServerSocket() throws IOException {
        on = new ServerSocket();
    }

    public KeptServerSocket(int port) throws IOException {
        this(port, 50, null);
    }

    public KeptServerSocket(int port, int backlog) throws IOException {
        this(port, backlog, null);
    }

    public KeptServerSocket(int port, int backlog, InetAddress address) throws IOException {
        this.backlog = backlog;
        on = new ServerSocket(port, backlog, address);
    }

    @Override
    public Socket accept() throws IOException {
        while (true) {
            ServerSocket now = on;
            try {
                return now.accept();
            } catch (SocketTimeoutException e) {
                throw e;
            } catch (IOException e) {
                if (closed || !now.isBound()) throw e;
                reopen(now, e);
            }
        }
    }

    /** A new socket on the port of [was], unless another thread has made one; [why] where the port can't be had again. */
    private void reopen(ServerSocket was, IOException why) throws IOException {
        synchronized (lock) {
            if (on != was) return;
            SocketAddress at = new InetSocketAddress(was.getInetAddress(), was.getLocalPort());
            int timeout = 0;
            try { timeout = was.getSoTimeout(); } catch (IOException ignored) { }
            try { was.close(); } catch (IOException ignored) { }
            // One that fails as soon as it is open again isn't opened over and over without a pause.
            boolean soon = System.currentTimeMillis() - reopened < 1_000;
            for (int i = 0; i < TRIES; i++) {
                if (i > 0 || soon) pause(why);
                if (closed) throw new SocketException("Socket closed");
                ServerSocket next = new ServerSocket();
                try {
                    next.setReuseAddress(true);
                    next.bind(at, backlog);
                    next.setSoTimeout(timeout);
                } catch (IOException e) {
                    try { next.close(); } catch (IOException ignored) { }
                    continue;
                }
                on = next;
                reopened = System.currentTimeMillis();
                System.err.println("I/Engine: an extension's server had been stopped by the system (" + why + "), open again");
                return;
            }
            // Told as closed, so an extension that asks opens another.
            closed = true;
            throw why;
        }
    }

    private void pause(IOException why) throws IOException {
        try {
            // Not holding up close.
            lock.wait(APART_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw why;
        }
    }

    @Override
    public void bind(SocketAddress endpoint) throws IOException {
        on.bind(endpoint);
    }

    @Override
    public void bind(SocketAddress endpoint, int backlog) throws IOException {
        this.backlog = backlog;
        on.bind(endpoint, backlog);
    }

    @Override
    public void close() throws IOException {
        closed = true;
        synchronized (lock) {
            on.close();
            lock.notifyAll();
        }
        super.close();
    }

    @Override public boolean isClosed() { return closed; }
    @Override public boolean isBound() { return on.isBound(); }
    @Override public InetAddress getInetAddress() { return on.getInetAddress(); }
    @Override public int getLocalPort() { return on.getLocalPort(); }
    @Override public SocketAddress getLocalSocketAddress() { return on.getLocalSocketAddress(); }
    @Override public void setSoTimeout(int timeout) throws SocketException { on.setSoTimeout(timeout); }
    @Override public int getSoTimeout() throws IOException { return on.getSoTimeout(); }
    @Override public void setReuseAddress(boolean yes) throws SocketException { on.setReuseAddress(yes); }
    @Override public boolean getReuseAddress() throws SocketException { return on.getReuseAddress(); }
    @Override public void setReceiveBufferSize(int size) throws SocketException { on.setReceiveBufferSize(size); }
    @Override public int getReceiveBufferSize() throws SocketException { return on.getReceiveBufferSize(); }
    @Override public String toString() { return on == null ? super.toString() : on.toString(); }

    /** As the system does it: the socket gone, though nobody closed this. */
    void takenAway() throws IOException {
        on.close();
    }
}
