import com.dsh.fastdrop.QrCode;

/** 打印指定版本、8 种掩码的矩阵，供 Python 参考实现逐位比对。 */
public class TestQr {
    public static void main(String[] args) {
        String text = args[0];
        int version = Integer.parseInt(args[1]);
        StringBuilder sb = new StringBuilder();
        for (int mask = 0; mask < 8; mask++) {
            QrCode q = QrCode.encodeExact(text, version, mask);
            sb.append("MASK ").append(mask).append(' ').append(q.size()).append('\n');
            for (int y = 0; y < q.size(); y++) {
                for (int x = 0; x < q.size(); x++) {
                    sb.append(q.get(x, y) ? '1' : '0');
                }
                sb.append('\n');
            }
        }
        System.out.print(sb);
    }
}
