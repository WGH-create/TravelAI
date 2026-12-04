package com.travelai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class TravelAiApplication {
    public static void main(String[] args) {
        // Open-Meteo 在本机优先解析 IPv6 会超时，固定 IPv4 后天气可走真实预报。
        System.setProperty("java.net.preferIPv4Stack", "true");
        SpringApplication.run(TravelAiApplication.class, args);
    }
}
