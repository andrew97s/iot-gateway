package com.zhian.gateway.third.others.mk.vs33c.protocol;

import cn.hutool.core.util.HexUtil;
import com.zhian.gateway.third.others.mk.vs33c.WaterPumpConsts;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 水泵协议 TCP 服务。设备主动连接并上传，平台在同一连接上应答和下发启停。
 */
@Slf4j
public class WaterPumpServer {

    private EventLoopGroup bossGroup;

    private EventLoopGroup workerGroup;

    private Channel serverChannel;

    private Listener listener;

    private final AtomicInteger serialSeq = new AtomicInteger(0);

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    private final Map<Integer, Pending> pending = new ConcurrentHashMap<>();

    public synchronized void start(int port, Listener pumpListener, int readerIdleSeconds) throws InterruptedException {
        this.listener = pumpListener;
        bossGroup = new NioEventLoopGroup(1);
        workerGroup = new NioEventLoopGroup();
        try {
            int idleSeconds = Math.max(readerIdleSeconds, 0);
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 128)
                    .option(ChannelOption.SO_REUSEADDR, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            if (idleSeconds > 0) {
                                ch.pipeline().addLast(new IdleStateHandler(idleSeconds, 0, 0));
                            }
                            ch.pipeline().addLast(new WaterPumpDecoder(), new PumpChannelHandler());
                        }
                    });
            serverChannel = bootstrap.bind(port).sync().channel();
            log.info("水泵协议服务已监听端口 {}", port);
        } catch (Exception ex) {
            stopQuietly();
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw (InterruptedException) ex;
            }
            throw new IllegalStateException("水泵协议端口绑定失败: " + port, ex);
        }
    }

    public synchronized void stop() {
        if (serverChannel == null && bossGroup == null) {
            return;
        }
        stopQuietly();
        log.info("水泵协议服务已停止");
    }

    public boolean isActive() {
        return serverChannel != null && serverChannel.isActive();
    }

    public Session getSession(String deviceCode) {
        return sessions.get(deviceCode);
    }

    /**
     * 连接仍在，但已经超过上报时限时关掉它，随后走断开回调同步离线。
     */
    public void closeIfSilent(String deviceCode, long timeoutMs) {
        Session session = sessions.get(deviceCode);
        if (session == null || session.channel == null || timeoutMs <= 0) {
            return;
        }
        synchronized (session) {
            long silentMs = System.currentTimeMillis() - session.lastSeen;
            if (silentMs < timeoutMs || !session.channel.isActive()) {
                return;
            }
            log.info("水泵连接静默超时，关闭 code={} silentMs={}", deviceCode, silentMs);
            session.channel.close();
        }
    }

    private void touch(Channel channel) {
        for (Session session : sessions.values()) {
            if (session.channel == channel) {
                synchronized (session) {
                    session.lastSeen = System.currentTimeMillis();
                }
                return;
            }
        }
    }

    public int nextSerial() {
        return serialSeq.updateAndGet(current -> current >= 65535 ? 1 : current + 1);
    }

    /**
     * @return 3 肯定应答，5 应答，6 否定应答，-1 不在线，-2 写失败，-3 超时
     */
    public int writeAndWait(String deviceCode, byte[] frame, int serial, int timeoutMs) {
        Session session = sessions.get(deviceCode);
        if (session == null || session.channel == null || !session.channel.isActive()) {
            return -1;
        }
        if (timeoutMs <= 0) {
            ChannelFuture future = session.channel.writeAndFlush(Unpooled.wrappedBuffer(frame));
            try {
                if (!future.await(3000)) {
                    return -2;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return -2;
            }
            return future.isSuccess() ? WaterPumpConsts.CMD_ACK : -2;
        }
        CompletableFuture<Integer> result = new CompletableFuture<>();
        pending.put(serial, new Pending(session.channel, result));
        session.channel.writeAndFlush(Unpooled.wrappedBuffer(frame)).addListener((ChannelFutureListener) future -> {
            if (!future.isSuccess()) {
                result.complete(-2);
            }
        });
        try {
            return result.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            return -3;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return -2;
        } catch (ExecutionException ex) {
            return -2;
        } finally {
            pending.remove(serial);
        }
    }

    private void stopQuietly() {
        List<String> codes = new ArrayList<>(sessions.keySet());
        for (Session session : sessions.values()) {
            if (session.channel != null) {
                session.channel.close();
            }
        }
        sessions.clear();
        for (Pending item : pending.values()) {
            item.future.complete(-2);
        }
        pending.clear();
        if (serverChannel != null) {
            serverChannel.close();
            serverChannel = null;
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully();
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully();
            workerGroup = null;
        }
        if (listener != null) {
            for (String code : codes) {
                try {
                    listener.onDisconnect(code);
                } catch (Exception ex) {
                    log.warn("水泵离线处理失败, code={}", code, ex);
                }
            }
        }
    }

    private void bind(WaterPumpFrame frame, Channel channel, String remoteIp) {
        Session session = new Session(frame.getDeviceCode(), frame.getSource(), frame.getMajor(), frame.getMinor(),
                frame.isEncrypted(), channel, remoteIp);
        Session previous = sessions.put(frame.getDeviceCode(), session);
        if (previous != null && previous.channel != channel && previous.channel.isActive()) {
            previous.channel.close();
        }
    }

    private List<String> unbind(Channel channel) {
        List<String> removed = new ArrayList<>();
        Iterator<Map.Entry<String, Session>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Session> entry = iterator.next();
            if (entry.getValue().channel == channel) {
                iterator.remove();
                removed.add(entry.getKey());
            }
        }
        for (Pending item : pending.values()) {
            if (item.channel == channel) {
                item.future.complete(-2);
            }
        }
        return removed;
    }

    private void completeAck(int serial, int command) {
        Pending item = pending.get(serial);
        if (item != null) {
            item.future.complete(command);
        }
    }

    /**
     * 设备上报和水泵断开回调。
     */
    public interface Listener {
        void onPumpUpload(WaterPumpFrame frame, String remoteIp);

        void onDisconnect(String deviceCode);
    }

    /**
     * 一台水泵的当前连接。
     */
    public static final class Session {
        private final String code;
        private final byte[] psn;
        private final int major;
        private final int minor;
        private final boolean encrypted;
        private final Channel channel;
        private final String remoteIp;
        private volatile long lastSeen = System.currentTimeMillis();

        private Session(String code, byte[] psn, int major, int minor, boolean encrypted, Channel channel, String remoteIp) {
            this.code = code;
            this.psn = psn == null ? new byte[16] : java.util.Arrays.copyOf(psn, 16);
            this.major = major;
            this.minor = minor;
            this.encrypted = encrypted;
            this.channel = channel;
            this.remoteIp = remoteIp;
        }

        public String getCode() {
            return code;
        }

        public byte[] getPsn() {
            return psn;
        }

        public int getMajor() {
            return major;
        }

        public int getMinor() {
            return minor;
        }

        public boolean isEncrypted() {
            return encrypted;
        }

        public String getRemoteIp() {
            return remoteIp;
        }

        public long getLastSeen() {
            return lastSeen;
        }
    }

    private static final class Pending {
        private final Channel channel;
        private final CompletableFuture<Integer> future;

        private Pending(Channel channel, CompletableFuture<Integer> future) {
            this.channel = channel;
            this.future = future;
        }
    }

    private final class PumpChannelHandler extends SimpleChannelInboundHandler<byte[]> {

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            log.info("水泵连接建立: {}", ctx.channel().remoteAddress());
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, byte[] msg) {
            log.info("receive :{}" ,HexUtil.encodeHexStr(msg));
            WaterPumpFrame frame = WaterPumpFrame.parse(msg);

            if (frame == null) {
                log.warn("水泵协议丢弃无法识别的报文, remote={}", ctx.channel().remoteAddress());
                return;
            }
            if (!frame.isChecksumOk()) {
                log.warn("水泵协议校验失败, serial={}, remote={}", frame.getSerial(), ctx.channel().remoteAddress());
                ctx.writeAndFlush(Unpooled.wrappedBuffer(frame.toReply(WaterPumpConsts.CMD_NAK)));
                return;
            }
            touch(ctx.channel());
            int reply = frame.replyCommand();
            if (reply > 0) {
                log.info("reply : {}" , HexUtil.encodeHexStr(frame.toReply(reply)));
                ctx.writeAndFlush(Unpooled.wrappedBuffer(frame.toReply(reply)));
            }
            if (frame.getCommand() == WaterPumpConsts.CMD_ACK
                    || frame.getCommand() == WaterPumpConsts.CMD_NAK
                    || frame.getCommand() == WaterPumpConsts.CMD_RESPONSE) {
                completeAck(frame.getSerial(), frame.getCommand());
            }
            if (frame.getStatus() != null) {
                bind(frame, ctx.channel(), remoteIp(ctx));
                final WaterPumpFrame upload = frame;
                final String ip = remoteIp(ctx);
                CompletableFuture.runAsync(() -> listener.onPumpUpload(upload, ip)).exceptionally(ex -> {
                    log.error("处理水泵上报失败, code={}", upload.getDeviceCode(), ex);
                    return null;
                });
                return;
            }
            if (frame.getCommand() == WaterPumpConsts.CMD_UPLOAD) {
                log.debug("忽略非水泵上传 code={} deviceType={} analog={}", frame.getDeviceCode(),
                        frame.getReportedDeviceType(), frame.getReportedAnalogType());
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof IdleStateEvent && ((IdleStateEvent) evt).state() == IdleState.READER_IDLE) {
                String code = null;
                long silentMs = -1;
                for (Session session : sessions.values()) {
                    if (session.channel == ctx.channel()) {
                        code = session.code;
                        silentMs = System.currentTimeMillis() - session.lastSeen;
                        break;
                    }
                }
                log.info("水泵上报超时，关闭连接 code={} remote={} silentMs={}", code, ctx.channel().remoteAddress(), silentMs);
                ctx.close();
                return;
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            List<String> codes = unbind(ctx.channel());
            log.info("水泵连接断开: {} codes={}", ctx.channel().remoteAddress(), codes);
            for (String code : codes) {
                CompletableFuture.runAsync(() -> listener.onDisconnect(code)).exceptionally(ex -> {
                    log.error("处理水泵离线失败, code={}", code, ex);
                    return null;
                });
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.warn("水泵连接异常 {}: {}", ctx.channel().remoteAddress(), cause.toString());
            ctx.close();
        }

        private String remoteIp(ChannelHandlerContext ctx) {
            if (ctx.channel().remoteAddress() instanceof InetSocketAddress) {
                return ((InetSocketAddress) ctx.channel().remoteAddress()).getAddress().getHostAddress();
            }
            return null;
        }
    }
}
