package com.zhian.gateway.third.others.mk.vs33c.protocol;

import com.zhian.gateway.third.others.mk.vs33c.WaterPumpConsts;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.util.List;

/**
 * 按帧头、长度和帧尾切分 TCP 流，处理粘包和半包。
 */
public class WaterPumpDecoder extends ByteToMessageDecoder {

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        while (in.readableBytes() >= 2) {
            int start = in.readerIndex();
            int readable = in.readableBytes();
            int header = -1;
            for (int i = 0; i < readable - 1; i++) {
                if (in.getByte(start + i) == 0x3D && in.getByte(start + i + 1) == 0x3D) {
                    header = start + i;
                    break;
                }
            }
            if (header < 0) {
                in.readerIndex(start + readable - 1);
                return;
            }
            if (header > start) {
                in.readerIndex(header);
            }
            if (in.readableBytes() < 30) {
                return;
            }
            int unitLength = in.getUnsignedShortLE(in.readerIndex() + 24);
            if (unitLength > WaterPumpConsts.MAX_UNIT_LENGTH) {
                in.skipBytes(1);
                continue;
            }
            int frameLength = 30 + unitLength;
            if (in.readableBytes() < frameLength) {
                return;
            }
            int tail = in.readerIndex() + frameLength;
            if (in.getByte(tail - 2) != 0x25 || in.getByte(tail - 1) != 0x25) {
                in.skipBytes(1);
                continue;
            }
            byte[] frame = new byte[frameLength];
            in.readBytes(frame);
            out.add(frame);
        }
    }
}
