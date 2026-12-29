package dev.sajid.aiplayer;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

/** A connection with nobody on the other end: everything sent to it is discarded. */
public class FakeConnection extends Connection {
    private volatile boolean kicked;

    public FakeConnection() {
        super(PacketFlow.SERVERBOUND);
    }

    public boolean wasKicked() {
        return kicked;
    }

    @Override public void send(Packet<?> packet) {}
    @Override public void send(Packet<?> packet, ChannelFutureListener listener) {}
    @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {}
    @Override public void flushChannel() {}
    @Override public void tick() {}
    @Override public boolean isConnected() { return true; }
    @Override public boolean isMemoryConnection() { return true; }
    @Override public void setReadOnly() {}
    @Override public void handleDisconnection() {}
    @Override public void disconnect(DisconnectionDetails details) { kicked = true; }
    @Override public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocol, T listener) {}
    @Override public void setupOutboundProtocol(ProtocolInfo<?> protocol) {}
}
