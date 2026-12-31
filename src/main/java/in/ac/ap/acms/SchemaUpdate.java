package in.ac.ap.acms;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

/**
 * Creates or updates the tables, triggers and permissions: java -jar app.jar migrate
 * It signs in as the owner of the tables. The app itself signs in as acms_app, which cannot do any of this.
 * All or nothing, and safe to run again.
 */
public class SchemaUpdate {
    /** In this order. permissions.sql must stay last. */
    private static final List<String> SCRIPTS = List.of("search-tables", "case-registration", "access-control", "login", "complaints", "workflow", "workflow-part-2", "accounts", "drafting", "statistics", "agents", "rules", "chats", "reports", "templates", "court-results", "case-import", "demo-cleanup", "permissions");

    public static int run() {
        try {
            run(System.getenv("DB_URL"), System.getenv("DB_USERNAME"), System.getenv("DB_PASSWORD"));
            System.out.println("The database schema is up to date.");
            return 0;
        } catch (Exception e) {
            System.err.println("The schema was not changed: " + e.getMessage());
            System.err.println("On a database made before the separate users existed, first follow \"Database users\" in README.md.");
            return 1;
        }
    }

    public static void run(String url, String user, String password) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            connection.setAutoCommit(false);
            ResourceDatabasePopulator scripts = new ResourceDatabasePopulator();
            for (String name : SCRIPTS) scripts.addScript(new ClassPathResource("db/" + name + ".sql"));
            scripts.setSqlScriptEncoding("UTF-8");
            scripts.populate(connection);
            connection.commit();
        }
    }
}
