package org.jetlinks.core.codec.layout;

import io.netty.buffer.ByteBuf;
import org.hswebframework.web.i18n.LocaleUtils;

/**
 * 字节布局接口，用于重新排列字节顺序
 *
 * <p>该接口定义了字节重排的标准操作，主要用于处理不同字节序（大小端）之间的转换。
 * 通过索引转换器数组来定义字节重排规则，支持2字节、4字节、8字节等多种布局。
 *
 * <p><strong>工作原理：</strong>
 * <ul>
 *   <li>每个布局都有一个索引转换器数组，定义了字节重排的规则</li>
 *   <li>索引转换器数组中的每个元素表示输出位置对应的输入位置</li>
 *   <li>例如：{1, 0} 表示将输入的第1个字节放在输出的第0个位置，输入的第0个字节放在输出的第1个位置</li>
 * </ul>
 *
 * <p><strong>预定义布局：</strong>
 * <ul>
 *   <li><strong>2字节布局：</strong> AB(正常), BA(交换)</li>
 *   <li><strong>4字节布局：</strong> AB_CD(正常), CD_AB(交换), BA_DC(部分交换), DA_BC(部分交换)</li>
 *   <li><strong>8字节布局：</strong> AB_CD_EF_GH(正常), GH_EF_CD_AB(交换), BA_DC_FE_HG(部分交换), HG_FE_DC_BA(完全反转)</li>
 * </ul>
 * 预定义实例由本接口统一创建，{@link ByteLayouts} 只负责注册和查询，避免二者的
 * 静态初始化顺序影响公共常量。
 *
 * <p><strong>使用示例：</strong>
 * <pre>{@code
 * // 创建4字节布局，将CD放在前面，AB放在后面
 * ByteLayout cdAbLayout = ByteLayout.CD_AB;
 *
 * // 输入字节：[0x01, 0x02, 0x03, 0x04]
 * ByteBuf input = Unpooled.wrappedBuffer(new byte[]{0x01, 0x02, 0x03, 0x04});
 *
 * // 重排字节
 * ByteBuf result = cdAbLayout.reorder(input);
 * // 结果：[0x03, 0x04, 0x01, 0x02]
 * }</pre>
 *
 * @author zhouhao
 * @see ByteLayoutImpl
 * @since 1.2.4
 */
public interface ByteLayout {

    //@formatter:off
     ByteLayout
        // 2字节
        AB = new DirectByteLayout("AB", 2),
        BA = create("BA", new int[]{1, 0}),
        // 4 字节
        AB_CD = new DirectByteLayout("AB_CD", 4),
        CD_AB = create("CD_AB", new int[]{2, 3, 0, 1}),
        BA_DC = create("BA_DC", new int[]{1, 0, 3, 2}),
        DC_BA = create("DC_BA", new int[]{3, 2, 1, 0}),

         // 8字节
        AB_CD_EF_GH = new DirectByteLayout("AB_CD_EF_GH", 8),
        GH_EF_CD_AB = create("GH_EF_CD_AB", new int[]{6, 7, 4, 5, 2, 3, 0, 1}),
        BA_DC_FE_HG = create("BA_DC_FE_HG", new int[]{1, 0, 3, 2, 5, 4, 7, 6}),
        HG_FE_DC_BA = create("HG_FE_DC_BA", new int[]{7, 6, 5, 4, 3, 2, 1, 0}),

        // 其他常见布局
        FE_HG_BA_DC = create("FE_HG_BA_DC", new int[]{5, 4, 7, 6, 1, 0, 3, 2}),
        DC_BA_HG_FE = create("DC_BA_HG_FE", new int[]{3, 2, 1, 0, 7, 6, 5, 4}),

        // 通用不定长布局
        BIG_ENDIAN = new DirectByteLayout("BIG_ENDIAN", -1),
        LITTLE_ENDIAN = new ReverseByteLayout("LITTLE_ENDIAN", -1),
        WORD_SWAP_2 = new WordSwapByteLayout("WORD_SWAP_2", -1, 2),
        WORD_REVERSE_2 = new WordReverseByteLayout("WORD_REVERSE_2", -1, 2)
    ;
    //@formatter:on


    static ByteLayout create(String id, int[] layout) {
        return new ByteLayoutImpl(id, layout);
    }

    /**
     * 创建一个反转布局
     *
     * @param id     布局标识
     * @param length 字节长度
     * @return 布局
     */
    static ByteLayout reverse(String id, int length) {
        return new ReverseByteLayout(id, length);
    }

    /**
     * 创建一个字交换布局
     *
     * @param id          布局标识
     * @param totalLength 总字节长度
     * @param wordLength  每个字的字节长度
     * @return 布局
     */
    static ByteLayout wordSwap(String id, int totalLength, int wordLength) {
        return new WordSwapByteLayout(id, totalLength, wordLength);
    }

    /**
     * 创建一个字内反转布局,按字长度进行内部反转。
     *
     * @param id          布局标识
     * @param totalLength 总字节长度,如果为 -1 则表示不限制长度
     * @param wordLength  字长度
     * @return 布局
     */
    static ByteLayout wordReverse(String id, int totalLength, int wordLength) {
        return new WordReverseByteLayout(id, totalLength, wordLength);
    }

    /**
     * 创建一个不限制长度的字内反转布局。
     *
     * @param id         布局标识
     * @param wordLength 字长度
     * @return 布局
     */
    static ByteLayout wordReverse(String id, int wordLength) {
        return wordReverse(id, -1, wordLength);
    }

    /**
     * 获取布局的唯一标识符
     *
     * <p>返回布局的字符串标识符，用于区分不同的字节布局。
     * 例如："AB"、"BA"、"CD_AB"、"HG_FE_DC_BA"等。
     *
     * @return 布局的唯一标识符
     */
    String getId();

    /**
     * 布局名称
     *
     * @return 名称
     */
    default String getName() {
        return LocaleUtils.resolveMessage(
            "message.byte.layout." + getId()+".name",
            getId());
    }

    /**
     * 获取布局的字节长度
     *
     * <p>返回该布局处理的字节数量。不同的布局支持不同的字节长度：
     * <ul>
     *   <li>2字节布局：返回 2</li>
     *   <li>4字节布局：返回 4</li>
     *   <li>8字节布局：返回 8</li>
     * </ul>
     *
     * @return 布局的字节长度
     */
    int byteLength();

    /**
     * 是否保持字节原样。原样布局不受名义宽度限制，也不需要知道元素边界。
     */
    default boolean isIdentity() {
        return false;
    }

    /**
     * 判断布局能否覆盖一个完整数据单元；低层 reorder 仍可用于显式局部窗口。
     * 动态分组布局应同时检查分组对齐，自定义布局可覆盖此方法声明约束。
     *
     * @param length 当前值或数组元素的字节数，不能使用整个报文或数组的总长度代替
     */
    default boolean isByteLengthSupported(int length) {
        return length >= 0 && (isIdentity() || byteLength() < 0 || byteLength() == length);
    }

    /**
     * 重新排列字节顺序
     *
     * <p>根据布局的索引转换器规则，重新排列输入字节缓冲区的字节顺序。
     * 该方法会直接修改输入的ByteBuf，并返回同一个ByteBuf实例以支持链式调用。
     *
     * <p><strong>操作说明：</strong>
     * <ul>
     *   <li>固定布局只处理声明的范围，动态布局处理全部可读字节；完整值边界由 Codec 校验</li>
     *   <li>根据索引转换器数组重新排列字节</li>
     *   <li>将重排后的字节写回原缓冲区</li>
     *   <li>返回修改后的缓冲区</li>
     * </ul>
     *
     * <p><strong>异常情况：</strong>
     * <ul>
     *   <li>如果输入为null，抛出 {@link IllegalArgumentException}</li>
     *   <li>如果输入字节数不足，抛出 {@link IllegalArgumentException}</li>
     *   <li>如果索引转换器无效，抛出 {@link IndexOutOfBoundsException}</li>
     * </ul>
     *
     * @param byteBuf 输入字节缓冲区（不会被自动释放）
     * @return 重排后的字节缓冲区（支持链式调用）
     * @throws IllegalArgumentException  如果输入为null或字节数不足
     * @throws IndexOutOfBoundsException 如果索引转换器无效
     */
    ByteBuf reorder(ByteBuf byteBuf);


}
