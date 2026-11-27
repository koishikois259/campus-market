package cn.campusmarket;

import cn.campusmarket.demo.desktop.DesktopDemoLauncher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class CampusMarketApplication {
    public static void main(String[] args) {
        if (DesktopDemoLauncher.shouldLaunchDesktop(args)) {
            DesktopDemoLauncher.launch(args);
            return;
        }
        SpringApplication.run(CampusMarketApplication.class, args);
    }
}
