package in.ac.ap.acms;

import in.ac.ap.acms.login.SetPassword;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AcmsApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("set-password")) System.exit(SetPassword.run(args));
        if (args.length > 0 && args[0].equals("migrate")) System.exit(SchemaUpdate.run());
        SpringApplication.run(AcmsApplication.class, args);
    }
}
