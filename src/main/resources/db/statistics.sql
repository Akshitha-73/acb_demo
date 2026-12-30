-- When the dashboard and AI analytics say that something is worth checking. An administrator can change these numbers. DEMO ASSUMPTIONS, to be confirmed by ACB.
CREATE TABLE IF NOT EXISTS workflow.pattern_limits (
    code text PRIMARY KEY,
    value integer NOT NULL CHECK (value BETWEEN 1 AND 1000)
);
INSERT INTO workflow.pattern_limits VALUES ('rise_percent', 50), ('rise_cases', 5), ('slow_cases', 5), ('load_times', 2), ('load_cases', 5), ('quiet_days', 30), ('own_agents', 10), ('own_rules', 10), ('chat_days', 90) ON CONFLICT DO NOTHING;
