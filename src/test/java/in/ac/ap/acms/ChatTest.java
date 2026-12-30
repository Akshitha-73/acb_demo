package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import in.ac.ap.acms.search.Chats;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The AI search as a chat: what it remembers, who can read it and when it is deleted. FollowUpTest has the rules for reading a question. */
class ChatTest extends RegistrationForms {
    private static final String IO = "demo.io1", ADMIN = "acb.harika.020", NOTES = "marked notes recovered from the desk drawer";
    @Autowired
    Chats chats;
    private String a, b;

    @BeforeEach
    void cases() throws Exception {
        jdbc.update("update workflow.pattern_limits set value=90 where code='chat_days'");
        a = create("TRAP");
        b = create("TRAP");
        jdbc.update("update casework.trap_details set complainant='Second Complainant' where case_id=?::uuid", b);
    }

    private String create(String type) throws Exception {
        return json(register(signedInAs(IO), form(type, IO)), "$.caseId");
    }

    private static String number(String id) {
        return jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, id);
    }

    private List<String> ask(String login, String chat, String topic, String question, Object... more) throws Exception {
        Map<String, Object> body = map("question", question, "chat", true, "chatId", chat, "caseId", topic);
        body.putAll(map(more));
        HttpResponse<String> r = signedInAs(login).post("/api/ai/search/answer", mapper.writeValueAsString(body));
        assertThat(r.statusCode()).as(question + r.body()).isEqualTo(200);
        return r.body().lines().toList();
    }

    private static <T> T first(List<String> lines, String field) {
        return JsonPath.read(lines.getFirst(), "$." + field);
    }

    private static String value(List<String> lines) {
        return JsonPath.read(lines.getLast(), "$.record.lines[0].rows[0][0].value");
    }

    private HttpResponse<String> open(String login, String chat) throws Exception {
        return signedInAs(login).get("/api/ai/chats/" + chat);
    }

    private static void takeAway(String caseId) {
        jdbc.update("update casework.case_assignments set status='ended', effective_to=now() where case_id=?::uuid", caseId);
    }

    @Test
    void remembersTheCaseAndSwitches() throws Exception {
        List<String> lines = ask(IO, null, null, "Who is the complainant in " + number(a) + "?");
        String chat = first(lines, "chatId");
        assertThat((String) first(lines, "caseNo")).isEqualTo(number(a));
        assertThat((Boolean) first(lines, "switched")).isTrue();
        assertThat(value(lines)).isEqualTo("Fictional Complainant");
        lines = ask(IO, chat, a, "What about " + number(b) + "?");
        assertThat((String) first(lines, "understood")).isEqualTo("Who is the complainant in " + number(b) + "?");
        assertThat((String) first(lines, "caseNo")).isEqualTo(number(b));
        assertThat(value(lines)).isEqualTo("Second Complainant");
        lines = ask(IO, chat, b, "And the amount demanded?");
        assertThat((Boolean) first(lines, "switched")).isFalse();
        assertThat(value(lines)).startsWith("5000");
        HttpResponse<String> old = open(IO, chat);
        assertThat((Integer) json(old, "$.turns.length()")).isEqualTo(3);
        assertThat((String) json(old, "$.caseNo")).isEqualTo(number(b));
        assertThat((String) json(old, "$.turns[0].askedAt")).matches("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d");
        assertThat((String) json(old, "$.turns[0].events[0].record.lines[0].rows[0][0].value")).isEqualTo("Fictional Complainant");
        assertThat(ai.prompts).as("the AI writes none of these").isEmpty();
    }

    @Test
    void asksWhichCaseAndThenAnswersInItsPlace() throws Exception {
        List<String> lines = ask(IO, null, null, "Compare " + number(a) + " and " + number(b));
        String chat = first(lines, "chatId");
        lines = ask(IO, chat, null, "Who is its complainant?");
        assertThat((String) JsonPath.read(lines.getLast(), "$.record.outcome")).isEqualTo("which_case");
        assertThat((List<String>) JsonPath.read(lines.getLast(), "$.record.choices[*].no")).containsExactlyInAnyOrder(number(a), number(b));
        lines = ask(IO, chat, b, "Who is its complainant?", "replaces", first(lines, "turnId"));
        assertThat(value(lines)).isEqualTo("Second Complainant");
        assertThat((Integer) json(open(IO, chat), "$.turns.length()")).as("the question about the case is replaced").isEqualTo(2);
    }

    /** "Compare A and B" answered from one case only: "it" is still unclear. */
    @Test
    void aComparisonNeverChoosesTheCase() throws Exception {
        indexDocuments();
        ai.answer = List.of("The marked notes were in the desk drawer [1].");
        List<String> lines = ask("demo.dg", null, null, "Compare the marked notes in the desk drawer of DEMO-013 and DEMO-014");
        assertThat((Object) JsonPath.read(lines.getLast(), "$.caseId")).isNull();
        lines = ask("demo.dg", first(lines, "chatId"), null, "Is it overdue?");
        assertThat((String) JsonPath.read(lines.getLast(), "$.record.outcome")).isEqualTo("which_case");
    }

    @Test
    void anEarlierAnswerIsNeverGivenToTheAi() throws Exception {
        indexDocuments();
        ai.answer = List.of("The marked notes were in the desk drawer [1].");
        List<String> lines = ask("demo.dg", null, null, NOTES);
        String chat = first(lines, "chatId");
        assertThat((String) JsonPath.read(lines.getLast(), "$.outcome")).isEqualTo("answered");
        String topic = JsonPath.read(lines.getLast(), "$.caseId");
        assertThat(topic).as("one case answered it").isNotNull();
        // As if an earlier answer had been wrong.
        jdbc.update("update ai.chat_turns set events=replace(events::text,'desk drawer','PURPLE SUITCASE')::jsonb where chat_id=?::uuid", chat);
        ai.prompts.clear();
        ask("demo.dg", chat, topic, "Which team entered the room and found the marked notes?");
        assertThat(ai.prompts).isNotEmpty();
        assertThat(String.join("\n", ai.prompts)).doesNotContain("PURPLE").doesNotContain(NOTES);
    }

    @Test
    void theRankOfAnOfficerComesFromTheDatabase() throws Exception {
        List<String> lines = ask(IO, null, a, "Who is the investigating officer?");
        lines = ask(IO, first(lines, "chatId"), a, "What is his designation?");
        assertThat((String) first(lines, "understood")).isEqualTo("What is the investigating officer's designation?");
        assertThat((String) JsonPath.read(lines.getLast(), "$.record.lines[0].field")).isEqualTo("officerRank");
        assertThat(value(lines)).isEqualTo("Inspector");
        assertThat(value(ask(IO, null, a, "What is the designation of the accused?"))).isEqualTo("Clerk");
    }

    @Test
    void nobodyElseCanOpenAChat() throws Exception {
        String chat = first(ask(IO, null, a, "Who is the complainant?"), "chatId");
        for (String login : List.of("demo.dg", "demo.range.a", "demo.io2", ADMIN)) {
            int refused = login.equals(ADMIN) ? 403 : 404;
            Browser other = signedInAs(login);
            assertThat(open(login, chat).statusCode()).as(login).isEqualTo(refused);
            assertThat(other.send("PUT", "/api/ai/chats/" + chat, "{\"title\":\"Mine\"}").statusCode()).as(login).isEqualTo(refused);
            assertThat(other.send("DELETE", "/api/ai/chats/" + chat, null).statusCode()).as(login).isEqualTo(refused);
            assertThat(other.get("/api/ai/chats").body()).as(login).doesNotContain(chat);
            assertThat(other.post("/api/ai/search/answer", mapper.writeValueAsString(map("question", "And the officer?", "chat", true, "chatId", chat))).statusCode()).as(login).isEqualTo(refused);
        }
        assertThat(open(IO, chat).statusCode()).isEqualTo(200);
    }

    @Test
    void aLostCaseHidesQuestionAnswerAndTitle() throws Exception {
        List<String> lines = ask(IO, null, null, "Who is the complainant in " + number(a) + "?");
        String chat = first(lines, "chatId");
        ask(IO, chat, a, "Who is the complainant in " + number(b) + "?");
        takeAway(a);
        HttpResponse<String> old = open(IO, chat);
        assertThat(old.body()).doesNotContain(number(a)).doesNotContain("Fictional Complainant").doesNotContain(a);
        assertThat((Boolean) json(old, "$.hidden")).isTrue();
        assertThat((String) json(old, "$.title")).isNull();
        assertThat((Boolean) json(old, "$.turns[0].hidden")).isTrue();
        assertThat((String) json(old, "$.turns[0].question")).isNull();
        assertThat((List<?>) json(old, "$.turns[0].events")).isEmpty();
        assertThat((Boolean) json(old, "$.turns[1].hidden")).as("the other case is still open to them").isFalse();
        assertThat(signedInAs(IO).get("/api/ai/chats").body()).contains(chat).doesNotContain(number(a));
        assertThat(signedInAs(IO).send("PUT", "/api/ai/chats/" + chat, "{\"title\":\"x\"}").statusCode()).as("the hidden name").isEqualTo(404);
        // The memory does not use it either: one known case is left.
        lines = ask(IO, chat, null, "Who is its complainant?");
        assertThat((List<String>) JsonPath.read(lines.getLast(), "$.record.choices[*].no")).containsExactly(number(b));
        // A lost case and one that never existed get the same reply.
        String lost = ask(IO, null, null, "Who is the complainant in " + number(a) + "?").getLast().replace(number(a), "X"), none = ask(IO, null, null, "Who is the complainant in ACB/2026/98765?").getLast().replace("ACB/2026/98765", "X");
        assertThat(lost).isEqualTo(none);
        assertThat(signedInAs(IO).send("DELETE", "/api/ai/chats/" + chat, null).statusCode()).as("it can still be deleted").isEqualTo(204);
    }

    @Test
    void saysThatTheCaseHasChanged() throws Exception {
        String chat = first(ask(IO, null, a, "Who is the complainant?"), "chatId");
        ask(IO, chat, a, "Who is the complainant in " + number(b) + "?");
        assertThat((List<Boolean>) json(open(IO, chat), "$.turns[*].changed")).containsExactly(false, false);
        jdbc.update("update casework.trap_details set complainant='New Name' where case_id=?::uuid", a);
        assertThat((List<Boolean>) json(open(IO, chat), "$.turns[*].changed")).containsExactly(true, false);
    }

    @Test
    void renameAndDelete() throws Exception {
        String chat = first(ask(IO, null, a, "Who is the complainant?"), "chatId");
        Browser browser = signedInAs(IO);
        assertThat(browser.send("PUT", "/api/ai/chats/" + chat, "{\"title\":\"  My   trap \"}").statusCode()).isEqualTo(204);
        assertThat((String) json(open(IO, chat), "$.title")).isEqualTo("My trap");
        for (String bad : List.of("", "   ", "x".repeat(81))) assertThat(browser.send("PUT", "/api/ai/chats/" + chat, "{\"title\":\"" + bad + "\"}").statusCode()).isEqualTo(400);
        assertThat(browser.send("DELETE", "/api/ai/chats/" + chat, null).statusCode()).isEqualTo(204);
        assertThat(open(IO, chat).statusCode()).isEqualTo(404);
        assertThat(count("select count(*) from ai.chat_turns where chat_id=?::uuid", chat)).isZero();
        assertThat(count("select count(*) from audit.events where action='document_search' and actor_user_id=?", userId(IO))).as("the audit log keeps the question").isPositive();
    }

    @Test
    void oldChatsAreDeletedAndTheAdministratorSetsTheDays() throws Exception {
        String old = first(ask(IO, null, a, "Who is the complainant?"), "chatId"), young = first(ask(IO, null, a, "Who is the officer?"), "chatId");
        jdbc.update("update ai.chats set last_used_at=now()-interval '91 days' where chat_id=?::uuid", old);
        jdbc.update("update ai.chats set last_used_at=now()-interval '89 days' where chat_id=?::uuid", young);
        assertThat(open(IO, old).statusCode()).as("gone before the hourly run").isEqualTo(404);
        assertThat(chats.deleteOld()).isEqualTo(1);
        assertThat(open(IO, young).statusCode()).isEqualTo(200);
        assertThat(signedInAs("demo.dg").send("PUT", "/api/ai/chat-days", "{\"days\":30}").statusCode()).isEqualTo(403);
        Browser admin = signedInAs(ADMIN);
        for (String bad : List.of("0", "366", "-1", "\"x\"", "null", "1.5")) assertThat(admin.send("PUT", "/api/ai/chat-days", "{\"days\":" + bad + "}").statusCode()).as(bad).isEqualTo(422);
        assertThat((Integer) json(admin.send("PUT", "/api/ai/chat-days", "{\"days\":30}"), "$.days")).isEqualTo(30);
        assertThat(count("select count(*) from audit.events where resource_type='time_limit' and reason like '%AI search chats%'")).isPositive();
        assertThat(open(IO, young).statusCode()).isEqualTo(404);
    }

    @Test
    void theAiIsOffButTheChatGoesOn() throws Exception {
        indexDocuments();
        ai.down = true;
        try {
            List<String> lines = ask("demo.dg", null, null, NOTES);
            assertThat((String) JsonPath.read(lines.getLast(), "$.outcome")).isEqualTo("ai_unavailable");
            assertThat(value(ask("demo.dg", first(lines, "chatId"), a, "Who is the complainant?"))).isEqualTo("Fictional Complainant");
        } finally {
            ai.down = false;
        }
    }
}
