package org.jetlinks.core.codec;

import io.netty.buffer.ByteBuf;
import org.hswebframework.web.i18n.LocaleUtils;
import org.jetlinks.core.codec.internal.arrays.ArrayCodec;
import org.jetlinks.core.codec.layout.ByteLayout;

import javax.annotation.Nonnull;

/**
 * 编解码接口,提供对对象和{@link ByteBuf}之间的编解码支持.
 *
 * @param <T> 类型
 * @author zhouhao
 * @since 1.2
 */
public interface Codec<T> {

    /**
     * 编解码针对的类型
     *
     * @return 类型
     */
    Class<T> forType();

    /**
     * 编解码标识
     *
     * @return 标识
     */
    String getId();

    /**
     * 名称
     *
     * @return 名称
     */
    default String getName() {
        return LocaleUtils.resolveMessage(
            "message.codec." + getId() + ".name",
            getId());
    }

    /**
     * 字节长度,标识编解码将会操作几个字节的数据,如果是动态数据将返回-1
     *
     * @return 字节长度
     */
    int byteLength();

    /**
     * 按已知的数据边界判断候选布局。动态字段仍需在重排时校验实际字节长度。
     * 数组和结构化 codec 应按元素或字段边界覆盖此方法及 reorder，不能整体换序。
     */
    default boolean isByteLayoutSupported(ByteLayout layout) {
        return byteLength() <= 0 || layout.isByteLengthSupported(byteLength());
    }

    /**
     * 按编解码器的数据边界调整布局。数组实现应保持元素顺序，仅调整各元素内部布局。
     * 此方法原地修改缓冲区，不改变读写索引，也不负责释放。
     * 固定标量只处理自己消费的字节；动态标量以传入的完整字段为范围。
     * 非原样固定布局必须覆盖完整值，不能隐式只改变前缀。
     *
     * @param payload 原始或已编码数据
     * @param layout 字节布局
     * @return 输入缓冲区
     * @since 1.3.3
     */
    default ByteBuf reorder(ByteBuf payload, ByteLayout layout) {
        int length = byteLength() > 0 ? byteLength() : payload.readableBytes();
        if (payload.readableBytes() < length
            || !isByteLayoutSupported(layout)
            || !layout.isByteLengthSupported(length)) {
            throw new IllegalArgumentException("Byte layout " + layout.getId()
                                                   + " is incompatible with codec " + getId()
                                                   + " and value length " + length);
        }
        // 较大报文中只重排当前值，不改变调用方索引及后续字段。
        layout.reorder(length == payload.readableBytes()
                           ? payload : payload.slice(payload.readerIndex(), length));
        return payload;
    }

    /**
     * 判断特定的字节长度是否受支持
     *
     * @param len len
     * @return 是否支持
     */
    default boolean isByteLengthSupported(int len) {
        return byteLength() == -1 || byteLength() == len;
    }

    /**
     * 解码数据,注意: 方法不会释放ByteBuf.
     *
     * @param payload ByteBuf
     * @return 解码结果
     */
    T decode(@Nonnull ByteBuf payload);

    /**
     * 编码数据
     *
     * @param body body
     * @param buf  ByteBuf
     * @return 解码结果
     */
    ByteBuf encode(T body, ByteBuf buf);

}
