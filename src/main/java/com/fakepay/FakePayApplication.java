package com.fakepay;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FakePayApplication {

    public static void main(String[] args) {
        // 계약의 시각은 KST(시간대 표기 없음). 서버 시간대와 상관없이 KST로 기록한다.
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        SpringApplication.run(FakePayApplication.class, args);
    }
}
