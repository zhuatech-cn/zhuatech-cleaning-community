package cn.zhuatech.cleaning;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

/**
 * 保洁预约与派工启动入口。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@SpringBootApplication
public class CleaningApplication {
    /** 启动服务。 */
    public static void main(String[] args) {
        SpringApplication.run(CleaningApplication.class, args);
    }

    /** 时间来源注入，便于测试边界。 */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
