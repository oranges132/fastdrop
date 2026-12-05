import com.dsh.fastdrop.HttpCore;
import com.dsh.fastdrop.Status;
import com.dsh.fastdrop.UploadRouter;

import java.io.File;

/** 桌面端测试壳：用同一份服务端代码跑一个真实 HTTP 服务，供 Python 客户端打。 */
public class TestMain {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        int port = Integer.parseInt(args[1]);
        Status st = new Status();
        UploadRouter router = new UploadRouter(dir, "<html><body>文件快传 TEST</body></html>", st);
        HttpCore core = new HttpCore(router);
        int actual = core.start(port);
        System.out.println("PORT " + actual);
        System.out.flush();
        while (true) {
            Thread.sleep(1000);
        }
    }
}
