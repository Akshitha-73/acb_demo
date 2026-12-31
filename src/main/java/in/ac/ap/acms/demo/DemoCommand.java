package in.ac.ap.acms.demo;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.account.NewUsers;
import in.ac.ap.acms.login.Passwords;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.Console;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.function.Function;

/**
 * The local commands that prepare the demo: docker exec -it acms-app java -jar app.jar demo create-users
 * They run only when DEMO_MODE is true, and there is no way to reach them from the browser. Each one changes everything it should, or nothing.
 */
public class DemoCommand {
    private static final String USAGE = """
            Usage, in this order:
              demo create-users             adds the four demo users
              demo set-passwords            asks for one password and sets it for all four
              demo archive-others           archives everybody who was there before them
              demo move-cases [day]         gives the 13 sample cases to Arjun, adds 3 tasks and sets the demo dates
            Before a demo:
              demo reset-dates [day]        sets the dates of the 10 listed cases again
              demo restart DEMO-013 [day]   puts the closure practice case back to its starting state
            The 100 old sample cases:
              demo clean-up                 closes some, gives the others to fictional officers and adds missing districts
              demo undo-clean-up            puts those cases back
            Fictional chargesheets and enquiry reports for AI search:
              demo add-documents            adds 12 documents to 12 sample cases
              demo remove-documents         withdraws them
            The day is the day of the demo, such as 2027-01-15. Without it, today is used.""";

    public static int run(String[] args) {
        Console console = System.console();
        Function<String, String> ask = question -> console == null ? null : String.valueOf(console.readPassword(question));
        DataSource source = new DriverManagerDataSource(System.getenv("DB_URL"), System.getenv("DB_USERNAME"), System.getenv("DB_PASSWORD"));
        return run(args, "true".equalsIgnoreCase(System.getenv("DEMO_MODE")), source, ask);
    }

    /** ask shows a question and returns what was typed, or null if nobody can type. */
    public static int run(String[] args, boolean demoMode, DataSource source, Function<String, String> ask) {
        if (!demoMode) return stop("This works only in demo mode. Set DEMO_MODE=true in .env first.");
        String command = args.length > 1 ? args[1] : "";
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DataSource.class, () -> source);
            context.register(Services.class);
            context.refresh();
            DemoUsers users = context.getBean(DemoUsers.class);
            DemoCases cases = context.getBean(DemoCases.class);
            switch (command) {
                case "create-users" -> users.create().forEach(System.out::println);
                case "set-passwords" -> setPasswords(users, ask);
                case "archive-others" -> System.out.println(users.archiveOthers() + " users were archived. Their names stay in old cases, reports and the audit log.");
                case "move-cases" -> cases.move(day(args, 2)).forEach(System.out::println);
                case "reset-dates" -> cases.resetDates(day(args, 2)).forEach(System.out::println);
                case "restart" -> cases.restart(args.length > 2 ? args[2] : "", day(args, 3)).forEach(System.out::println);
                case "clean-up" -> context.getBean(OldCases.class).cleanUp().forEach(System.out::println);
                case "undo-clean-up" -> context.getBean(OldCases.class).undo().forEach(System.out::println);
                case "add-documents" -> context.getBean(SampleDocuments.class).add().forEach(System.out::println);
                case "remove-documents" -> context.getBean(SampleDocuments.class).remove().forEach(System.out::println);
                default -> {
                    return stop(USAGE);
                }
            }
            System.out.println("Done.");
            return 0;
        } catch (DemoProblem | ResponseStatusException e) {
            return stop((e instanceof ResponseStatusException r ? r.getReason() : e.getMessage()) + ". Nothing was changed.");
        } catch (InvalidForm e) {
            return stop("The rules of the form refused this: " + e.body.get("errors") + ". Nothing was changed.");
        }
    }

    private static void setPasswords(DemoUsers users, Function<String, String> ask) {
        String password = ask.apply("One password for all four demo users (at least " + users.minLength() + " characters, not shown): ");
        if (password == null) throw new DemoProblem("Run this in a terminal window: the password must be typed by hand");
        if (!password.equals(ask.apply("Type it again: "))) throw new DemoProblem("The two passwords are different");
        users.setPassword(password);
    }

    private static LocalDate day(String[] args, int at) {
        if (args.length <= at) return LocalDate.now(FieldReader.INDIA);
        try {
            return LocalDate.parse(args[at]);
        } catch (DateTimeParseException e) {
            throw new DemoProblem("Write the day like this: 2027-01-15");
        }
    }

    private static int stop(String message) {
        System.err.println(message);
        return 1;
    }

    /** The same services as in the running app, so the same rules apply. No web server and no AI. Not a @Configuration, or the running app would find it too. */
    @EnableTransactionManagement(proxyTargetClass = true)
    @Import({CaseAccess.class, AuditLog.class, NewUsers.class, AssignmentService.class, NotificationService.class, WorkflowService.class, DeadlineService.class, TaskService.class, DemoUsers.class, DemoCases.class, OldCases.class, SampleDocuments.class})
    static class Services {
        @Bean
        JdbcTemplate jdbcTemplate(DataSource source) {
            return new JdbcTemplate(source);
        }

        @Bean
        NamedParameterJdbcTemplate namedJdbcTemplate(JdbcTemplate jdbc) {
            return new NamedParameterJdbcTemplate(jdbc);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager manager) {
            return new TransactionTemplate(manager);
        }

        @Bean
        Passwords passwords(JdbcTemplate jdbc) {
            return Passwords.forCommand(jdbc);
        }

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.shared();
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
