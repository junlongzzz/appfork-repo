package plus.junlong.appfork.source;

/**
 * 更新源执行失败（区别于“无更新”）
 */
public class UpdateException extends RuntimeException {

    public UpdateException(String message) {
        super(message);
    }

    public UpdateException(String message, Throwable cause) {
        super(message, cause);
    }
}
