package in.ac.ap.acms;

import in.ac.ap.acms.demo.DemoCommand;
import in.ac.ap.acms.login.SetPassword;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@SpringBootApplication
public class AcmsApplication {
    /** Tests replace it, to check due dates. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("set-password")) System.exit(SetPassword.run(args));
        if (args.length > 0 && args[0].equals("demo")) System.exit(DemoCommand.run(args));
        if (args.length > 0 && args[0].equals("migrate")) System.exit(SchemaUpdate.run());
        SpringApplication.run(AcmsApplication.class, args);
    }
}
