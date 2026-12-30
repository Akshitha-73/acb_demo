package in.ac.ap.acms.search;

import com.fasterxml.jackson.annotation.JsonRawValue;
import in.ac.ap.acms.access.CaseAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds passages by meaning and by keywords. Access rules are part of the query, so blocked text never reaches this code. */
@Service
public class PassageSearch {
    private static final Logger log = LoggerFactory.getLogger(PassageSearch.class);
    /** The case number formats used in ACMS: ACB/2026/00100, ACB-2026-1A2B3C4D and DEMO-014. */
    private static final Pattern CASE_NUMBER = Pattern.compile("\\b(?:ACB/\\d{4}/\\d+|ACB-\\d{4}-[0-9A-F]{8}|DEMO-\\d+)\\b", Pattern.CASE_INSENSITIVE);

    /** With a documentId, only that document is searched. The access rules still apply to it. */
    public record Filters(String caseType, String stage, UUID unitId, LocalDate from, LocalDate to, UUID documentId, UUID caseId, String documentType) {
        public static final Filters NONE = new Filters(null, null, null, null, null, null, null, null);
    }

    /** The document type of the case details themselves. They have no document: documentId is null. */
    static final String CASE_RECORD = "case_record";

    /** "highlighted" marks matching words with the characters U+0001 and U+0002. */
    public record Result(UUID documentId, String title, String documentType, UUID caseUuid, String caseNo, String caseType, String stage, String unit,
                         Integer pageFrom, Integer pageTo, String text, String highlighted, Double similarity, boolean caseNumberMatch,
                         boolean otherLanguage, int similarCount, @JsonRawValue String similarDocuments) {
        boolean caseRecord() {
            return documentId == null;
        }
    }

    /** strong: most of the question's words are in the case details. */
    private record Found(Result record, boolean strong) {
    }

    public record Results(List<Result> passages, boolean aiAvailable, Set<String> caseNumbers) {
    }

    private static final String TERMS = """
            , terms as (
                -- Telugu adds endings to words, so Telugu words match on their beginning.
                select lexeme, case when lexeme ~ '[\\u0C00-\\u0C7F]'
                    then quoted.start || left(quoted.word, greatest(4, ceil(length(quoted.word) * 0.7)::int)) || ''':*'
                    else quoted.start || quoted.word || '''' end word_query
                from unnest(to_tsvector('english', translate(:question, chr(8204) || chr(8205), '')))
                cross join lateral (select '''' as start, replace(replace(lexeme, '\\', '\\\\'), '''', '''''') as word) quoted
            """;

    private static final String NAME_MATCH = """
            exists (select 1 from casework.case_parties cp where cp.case_id = c.case_id and length(cp.person_name) > 4
                      and position(lower(cp.person_name) in lower(:question)) > 0)
              or exists (select 1 from casework.case_assignments ca join iam.users officer on officer.user_id = ca.user_id
                         where ca.case_id = c.case_id and ca.status = 'active' and position(lower(officer.display_name) in lower(:question)) > 0) name_match""";

    private static final String CASE_FILTERS = """
                  and (cast(:caseId as uuid) is null or c.case_id = cast(:caseId as uuid))
                  and (cast(:caseType as text) is null or c.case_type_id = (select case_type_id from ref.case_types where code = :caseType))
                  and (cast(:stage as text) is null or c.current_stage_id = (select stage_id from ref.lifecycle_stages where code = :stage))
                  and (cast(:unitId as uuid) is null or c.primary_unit_id in (
                        with recursive chosen as (select cast(:unitId as uuid) unit_id
                                                  union select u.unit_id from chosen join org.units u on u.parent_unit_id = chosen.unit_id)
                        select unit_id from chosen))
                  and (cast(:from as date) is null or (coalesce(c.registered_at, c.opened_at) at time zone 'Asia/Kolkata')::date >= :from)
                  and (cast(:to as date) is null or (coalesce(c.registered_at, c.opened_at) at time zone 'Asia/Kolkata')::date <= :to)
            """;

    private static final String SEARCH = CaseAccess.WITH_VISIBLE_CASES + TERMS + """
            ), allowed as (
                select p.*, (p.content ~ '[\\u0C00-\\u0C7F]') <> (:question ~ '[\\u0C00-\\u0C7F]') other_language, d.document_type, c.case_no, c.case_type_id, c.current_stage_id, c.primary_unit_id,
                       case when p.embedding_model = :embeddingModel then 1 - (p.embedding <=> cast(:vector as vector)) end similarity,
                       upper(c.case_no) = any(cast(:caseNumbers as text[])) case_number_match,
                       """ + NAME_MATCH + """
                from visible_cases v
                join casework.cases c on c.case_id = v.case_id
                join docs.documents d on d.case_id = c.case_id and d.status = 'active'
                join docs.search_passages p on p.document_id = d.document_id and p.document_version_id = d.current_version_id
                where (cast(:documentId as uuid) is null or d.document_id = cast(:documentId as uuid))
                  and (cast(:documentType as text) is null or d.document_type = :documentType)
            """ + CASE_FILTERS + """
            ), weighted_terms as (
                -- Rare words count for more than common ones.
                select t.word_query::tsquery q, ln(1 + (select count(*) from allowed)::numeric
                    / (1 + (select count(*) from allowed a where a.keywords @@ t.word_query::tsquery))) weight
                from terms t
            ), matched as (
                select a.*, k.matches, k.keyword_score, (select count(*) from weighted_terms) term_count
                from allowed a
                cross join lateral (select count(*) matches, coalesce(sum(w.weight), 0) keyword_score from weighted_terms w where a.keywords @@ w.q) k
            ), relevant as (
                select *, row_number() over (partition by similar_key order by case_number_match desc, name_match desc,
                              coalesce(similarity, 0) desc, keyword_score desc, passage_id) place_in_group,
                          count(*) over (partition by similar_key) group_size
                from matched
                where case_number_match or name_match or similarity >= :minSimilarity
                   or (matches = term_count and matches > 0)
                   or (similarity is null and matches > 0 and matches * 2 >= term_count)
            ), ranked as (
                select *, rank() over (order by similarity desc nulls last) meaning_rank, rank() over (order by keyword_score desc) keyword_rank
                from relevant where place_in_group = 1
            )
            select r.*, ct.name case_type, s.name stage, u.unit_name,
                   coalesce(ts_headline('english', r.content, (select string_agg(word_query, ' | ') from terms)::tsquery,
                                        'HighlightAll=true, StartSel=' || chr(1) || ', StopSel=' || chr(2)), r.content) highlighted,
                   (select coalesce(jsonb_agg(o.item), '[]') from (
                        select distinct jsonb_build_object('documentId', x.document_id, 'title', x.title, 'caseNo', x.case_no) item
                        from relevant x where x.similar_key = r.similar_key and x.document_id <> r.document_id limit 20) o)::text similar_documents
            from ranked r
            join ref.case_types ct on ct.case_type_id = r.case_type_id
            left join ref.lifecycle_stages s on s.stage_id = r.current_stage_id
            left join org.units u on u.unit_id = r.primary_unit_id
            order by r.case_number_match::int + r.name_match::int * 0.5
                     + case when r.similarity is null then 0 else 1.0 / (60 + r.meaning_rank) end
                     -- Keywords cannot match across languages, so those passages count their meaning rank twice.
                     + case when r.matches > 0 then 1.0 / (60 + r.keyword_rank)
                            when r.other_language and r.similarity is not null then 1.0 / (60 + r.meaning_rank) else 0 end desc, r.passage_id
            limit :limit
            """;

    /**
     * Finds cases by the words of their details, as they are in the database now. There is no index to wait for, so a case is found as soon as it is saved.
     * A withdrawn evidence item is left out. The text that is shown comes from CaseText.
     */
    private static final String CASES = CaseAccess.WITH_VISIBLE_CASES + TERMS + """
            ), allowed as (
                select c.*, upper(c.case_no) = any(cast(:caseNumbers as text[])) case_number_match,
                       """ + NAME_MATCH + """
                       ,
                       to_tsvector('english', translate(concat_ws(' ', c.case_no, ct.name, c.summary, 'case type unit stage district place incident registered', s.name, u.unit_name,
                           (select concat_ws(' ', r.incident_place, l.label) from casework.case_registrations r
                              left join ref.lookup_values l on l.lookup_type = 'district' and l.locale = 'en' and l.code = r.district where r.case_id = c.case_id),
                           (select 'investigating officer ' || string_agg(o.display_name, ' ') from casework.case_assignments a join iam.users o on o.user_id = a.user_id
                             where a.case_id = c.case_id and a.status = 'active' and a.effective_to is null),
                           (select string_agg(concat_ws(' ', p.role_in_case, p.person_name, p.organization_name, p.designation, dp.name), ' ') from casework.case_parties p
                              left join org.departments dp on dp.department_id = p.department_id where p.case_id = c.case_id),
                           (select 'legal section ' || string_agg(ls.section_label, ' ') from casework.case_legal_sections ls where ls.case_id = c.case_id),
                           (select 'evidence ' || string_agg(concat_ws(' ', e.evidence_no, e.description), ' ') from docs.evidence_items e
                             where e.case_id = c.case_id and e.set_aside_at is null and e.custody_status <> 'withdrawn'),
                           (select string_agg(replace(f.key, '_', ' ') || ' ' || f.value, ' ') from (
                                select to_jsonb(x) j from casework.trap_details x where x.case_id = c.case_id
                                union all select to_jsonb(x) from casework.da_details x where x.case_id = c.case_id
                                union all select to_jsonb(x) from casework.misconduct_details x where x.case_id = c.case_id
                                union all select to_jsonb(x) from casework.surprise_check_details x where x.case_id = c.case_id
                                union all select to_jsonb(x) from casework.discreet_enquiry_details x where x.case_id = c.case_id
                                union all select to_jsonb(x) from casework.regular_enquiry_details x where x.case_id = c.case_id) details
                              cross join lateral jsonb_each_text(details.j) f where f.value is not null and f.key <> 'case_id')), chr(8204) || chr(8205), '')) keywords,
                       ct.name case_type, s.name stage, u.unit_name
                from visible_cases v
                join casework.cases c on c.case_id = v.case_id
                join ref.case_types ct on ct.case_type_id = c.case_type_id
                left join ref.lifecycle_stages s on s.stage_id = c.current_stage_id
                left join org.units u on u.unit_id = c.primary_unit_id
                where true
            """ + CASE_FILTERS + """
            ), weighted_terms as (
                select t.word_query::tsquery q, ln(1 + (select count(*) from allowed)::numeric / (1 + (select count(*) from allowed a where a.keywords @@ t.word_query::tsquery))) weight from terms t
            ), matched as (
                select a.*, coalesce((select sum(w.weight) from weighted_terms w where a.keywords @@ w.q) / nullif((select sum(weight) from weighted_terms), 0), 0) share from allowed a
            )
            select case_id, case_no, case_type, stage, unit_name, case_number_match, share from matched
            where case_number_match or cardinality(cast(:caseNumbers as text[])) = 0 and (cast(:caseId as uuid) is not null or name_match and share > 0 or share >= :minShare)
            order by case_number_match desc, share desc, name_match desc, case_no desc limit :limit
            """;
    /** How much of the question must be in the details of a case, when the question does not name the case. Rare words count for more. */
    private static final double MIN_SHARE = 0.6;
    private static final int MAX_CASES = 3, LONGEST_CASE_TEXT = 2400;

    private final NamedParameterJdbcTemplate jdbc;
    private final AiClient ai;
    private final CaseText caseText;
    private final double minSimilarity;
    private final int maxResults;

    public PassageSearch(NamedParameterJdbcTemplate jdbc, AiClient ai, CaseText caseText, @Value("${acms.search.min-similarity}") double minSimilarity,
                         @Value("${acms.search.max-results}") int maxResults) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.caseText = caseText;
        this.minSimilarity = minSimilarity;
        this.maxResults = maxResults;
    }

    public Results search(UUID userId, String question, Filters filters) {
        String vector = null;
        try {
            vector = Arrays.toString(ai.embedQuestion(question));
        } catch (Exception e) {
            log.warn("Searching by keywords only, because the embedding model is not available: {}", e.toString());
        }
        Set<String> caseNumbers = new LinkedHashSet<>();
        Matcher matcher = CASE_NUMBER.matcher(question);
        while (matcher.find()) caseNumbers.add(matcher.group().toUpperCase(Locale.ROOT));

        MapSqlParameterSource values = new MapSqlParameterSource()
                .addValue("userId", userId).addValue("question", question)
                .addValue("vector", vector, Types.VARCHAR).addValue("embeddingModel", ai.embeddingModel())
                .addValue("caseNumbers", "{" + String.join(",", caseNumbers.stream().map(n -> '"' + n + '"').toList()) + "}")
                .addValue("caseType", filters.caseType(), Types.VARCHAR).addValue("stage", filters.stage(), Types.VARCHAR)
                .addValue("unitId", filters.unitId() == null ? null : filters.unitId().toString(), Types.VARCHAR)
                .addValue("documentId", filters.documentId() == null ? null : filters.documentId().toString(), Types.VARCHAR)
                .addValue("caseId", filters.caseId() == null ? null : filters.caseId().toString(), Types.VARCHAR).addValue("documentType", filters.documentType(), Types.VARCHAR)
                .addValue("from", filters.from(), Types.DATE).addValue("to", filters.to(), Types.DATE)
                .addValue("minSimilarity", minSimilarity).addValue("limit", maxResults);
        List<Result> passages = jdbc.query(SEARCH, values, (rs, i) -> new Result(
                rs.getObject("document_id", UUID.class), rs.getString("title"), rs.getString("document_type"),
                rs.getObject("case_id", UUID.class), rs.getString("case_no"), rs.getString("case_type"), rs.getString("stage"), rs.getString("unit_name"),
                rs.getObject("page_from", Integer.class), rs.getObject("page_to", Integer.class), rs.getString("content"), rs.getString("highlighted"),
                rs.getObject("similarity", Double.class), rs.getBoolean("case_number_match"), rs.getBoolean("other_language"), rs.getInt("group_size") - 1, rs.getString("similar_documents")));
        boolean caseDetails = filters.documentId() == null && (filters.documentType() == null || filters.documentType().equals(CASE_RECORD));
        passages = withCases(passages, caseDetails ? cases(values) : List.of());
        // Asking about a case the user cannot open must not bring back text about other cases.
        if (!caseNumbers.isEmpty() && passages.stream().noneMatch(Result::caseNumberMatch)) passages = List.of();
        // Without the AI, an English question finds no word in a Telugu document. The user chose this document, so show its beginning.
        else if (vector == null && passages.isEmpty() && filters.documentId() != null) passages = wholeDocument(userId, filters.documentId()).passages().stream().limit(maxResults).toList();
        return new Results(passages, vector != null, caseNumbers);
    }

    private List<Found> cases(MapSqlParameterSource values) {
        return jdbc.query(CASES, values.addValue("minShare", MIN_SHARE).addValue("limit", MAX_CASES), (rs, i) -> {
            UUID caseId = rs.getObject("case_id", UUID.class);
            String text = caseText.of(caseId).strip();
            if (text.length() > LONGEST_CASE_TEXT) text = text.substring(0, Math.max(LONGEST_CASE_TEXT / 2, text.lastIndexOf('\n', LONGEST_CASE_TEXT)));
            return new Found(new Result(null, "Case record", CASE_RECORD, caseId, rs.getString("case_no"), rs.getString("case_type"), rs.getString("stage"), rs.getString("unit_name"),
                    null, null, text, text, null, rs.getBoolean("case_number_match"), false, 0, "[]"), rs.getDouble("share") >= MIN_SHARE);
        });
    }

    /** Case details that hold most of the question's words come first, the others last. */
    private List<Result> withCases(List<Result> passages, List<Found> cases) {
        List<Result> all = new ArrayList<>(cases.stream().filter(Found::strong).map(Found::record).toList());
        all.addAll(passages.subList(0, Math.min(passages.size(), maxResults - cases.size())));
        cases.stream().filter(c -> !c.strong()).map(Found::record).forEach(all::add);
        return all;
    }

    /** Every passage of one document, in reading order. Empty if the user cannot open it, like a document that does not exist. */
    public WholeDocument wholeDocument(UUID userId, UUID documentId) {
        List<int[]> places = new ArrayList<>();
        List<Result> passages = jdbc.query(CaseAccess.WITH_VISIBLE_CASES + """
                select p.*, d.document_type, c.case_no, ct.name case_type, s.name stage, u.unit_name
                from visible_cases v
                join casework.cases c on c.case_id = v.case_id
                join docs.documents d on d.case_id = c.case_id and d.status = 'active'
                join docs.search_passages p on p.document_id = d.document_id and p.document_version_id = d.current_version_id
                join ref.case_types ct on ct.case_type_id = c.case_type_id
                left join ref.lifecycle_stages s on s.stage_id = c.current_stage_id
                left join org.units u on u.unit_id = c.primary_unit_id
                where d.document_id = :documentId
                order by p.passage_no
                """, Map.of("userId", userId, "documentId", documentId), (rs, i) -> {
            places.add(new int[]{rs.getInt("char_start"), rs.getInt("char_end")});
            return new Result(
                rs.getObject("document_id", UUID.class), rs.getString("title"), rs.getString("document_type"),
                rs.getObject("case_id", UUID.class), rs.getString("case_no"), rs.getString("case_type"), rs.getString("stage"), rs.getString("unit_name"),
                rs.getObject("page_from", Integer.class), rs.getObject("page_to", Integer.class), rs.getString("content"), rs.getString("content"),
                null, false, false, 0, "[]");
        });
        return WholeDocument.of(passages, places);
    }

    /** Those of these documents that the user can open. */
    List<UUID> readable(UUID userId, List<UUID> documents) {
        if (documents.isEmpty()) return List.of();
        return jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select d.document_id from docs.documents d join visible_cases using (case_id) where d.document_id in (:documents) and d.status = 'active'",
                Map.of("userId", userId, "documents", documents), UUID.class);
    }

    /** The case of a document, or nothing if this user cannot open it. */
    public Optional<UUID> caseOf(UUID userId, UUID documentId) {
        return jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select d.case_id from docs.documents d join visible_cases using (case_id) where d.document_id = :documentId and d.status = 'active'",
                Map.of("userId", userId, "documentId", documentId), UUID.class).stream().findFirst();
    }

    /** Filter choices, limited to cases the user can read. */
    public Map<String, Object> filterChoices(UUID userId) {
        String cases = CaseAccess.WITH_VISIBLE_CASES + """
                , searchable as (select c.* from visible_cases v join casework.cases c on c.case_id = v.case_id)
                """;
        Map<String, Object> params = Map.of("userId", userId);
        return Map.of(
                "documentTypes", jdbc.queryForList(cases + "select distinct d.document_type from docs.documents d join searchable using (case_id) where d.status = 'active' order by 1", params, String.class),
                "caseTypes", jdbc.queryForList(cases + "select code, name from ref.case_types where case_type_id in (select case_type_id from searchable) order by name", params),
                "stages", jdbc.queryForList(cases + "select code, name from ref.lifecycle_stages where stage_id in (select current_stage_id from searchable) order by sequence_no", params),
                "units", jdbc.queryForList(cases + "select unit_id::text id, unit_name name, unit_type type from org.units where unit_id in (select primary_unit_id from searchable) order by unit_name", params));
    }
}
