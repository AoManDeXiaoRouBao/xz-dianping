package com.hmdp.utils;

public class SystemConstants {
    /**
     * 笔记图片的落盘目录。
     * 默认放在工作目录下的 data/imgs，可用启动参数覆盖：
     * -Dhmdp.upload.dir=/path/to/imgs
     */
    public static final String IMAGE_UPLOAD_DIR =
            System.getProperty("hmdp.upload.dir", "data/imgs/");
    public static final String USER_NICK_NAME_PREFIX = "user_";
    public static final int DEFAULT_PAGE_SIZE = 5;
    public static final int MAX_PAGE_SIZE = 10;
}
