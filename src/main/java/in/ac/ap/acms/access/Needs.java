package in.ac.ap.acms.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * What a route needs. Every route must have this: {@link RouteRules} refuses one without it, for everybody.
 * The value is a permission from iam.permissions, such as "report:read", or one of the constants below.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Needs {
    /** Open before sign-in. The address must also be listed in SecurityConfig. */
    String NOTHING = "nothing";
    /** Any signed-in user. */
    String SIGN_IN = "sign-in";
    /** The ranks that may register cases: see CaseAccess.REGISTERING_OFFICERS. */
    String REGISTRAR = "registrar";
    /** The DG only. */
    String DIRECTOR = "director";
    /** The ranks that may make AI agents and workflow rules of their own: Inspector, DSP and DG. */
    String OWN_AGENT = "own-agent";

    String value();
}
