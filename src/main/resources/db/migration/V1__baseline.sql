-- Baseline schema matching JPA entities. Generated from Hibernate MySQL DDL, then hardened.
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;
CREATE TABLE alternative_plan (archived bit not null, changed_node_count integer not null, extra_cost decimal(38,2), extra_delay_minutes integer not null, round_no integer not null, created_at datetime(6), id bigint not null auto_increment, trip_id bigint not null, version bigint not null, summary varchar(2000), title varchar(255), status enum ('ACCEPTED','PROPOSED','REJECTED','VOTING'), strategy enum ('MIN_CHANGE','MIN_DELAY','MIN_EXTRA_COST'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE change_log (extra_cost decimal(38,2), created_at datetime(6), id bigint not null auto_increment, refund_deadline datetime(6), related_plan_id bigint, trip_id bigint not null, details varchar(2000), description varchar(255), type enum ('APPLIED','REVERTED'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE chat_message (conversation_id bigint not null, created_at datetime(6), id bigint not null auto_increment, sender_id bigint not null, shared_guide_id bigint, content varchar(2000), shared_guide_city varchar(255), shared_guide_cover varchar(255), shared_guide_title varchar(255), kind enum ('GUIDE','TEXT'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE conversation (created_at datetime(6), group_id bigint, id bigint not null auto_increment, last_message_at datetime(6), usera_id bigint, userb_id bigint, type enum ('DIRECT','GROUP'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE discussion_post (author_id bigint not null, created_at datetime(6), id bigint not null auto_increment, trip_id bigint not null, body varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE discussion_post_liked_by (discussion_post_id bigint not null, liked_by bigint) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE external_event (latitude float(53), longitude float(53), radius_km float(53), temp_max float(53), temp_min float(53), created_at datetime(6), end_time datetime(6), id bigint not null auto_increment, start_time datetime(6), trip_id bigint, description varchar(255), place_name varchar(255), source varchar(255), title varchar(255), trip_title varchar(255), event_type enum ('ATTRACTION_CLOSURE','LARGE_EVENT','ROAD_WORK','TRAFFIC_CONTROL','WEATHER'), severity enum ('CRITICAL','HIGH','LOW','MEDIUM'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE friendships (addressee_id bigint not null, created_at datetime(6) not null, id bigint not null auto_increment, requester_id bigint not null, updated_at datetime(6), status enum ('ACCEPTED','PENDING','REJECTED') not null, primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE group_member (group_id bigint not null, id bigint not null auto_increment, user_id bigint not null, role enum ('MEMBER','OWNER'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE guide_comment (author_id bigint not null, created_at datetime(6), guide_id bigint not null, id bigint not null auto_increment, body varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE guide_template_node (cost decimal(38,2), day_index integer not null, latitude float(53), longitude float(53), sequence_order integer not null, guide_id bigint not null, id bigint not null auto_increment, end_time varchar(255), name varchar(255), place_name varchar(255), start_time varchar(255), node_type enum ('ATTRACTION','LODGING','MEAL','OTHER','TRANSPORT'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE idempotency_record (response_status integer, created_at datetime(6) not null, id bigint not null auto_increment, lease_until datetime(6) not null, updated_at datetime(6) not null, user_id bigint not null, owner_token varchar(64) not null, request_hash varchar(64) not null, idem_key varchar(128) not null, endpoint varchar(190) not null, response_body TEXT, status enum ('COMPLETED','IN_PROGRESS') not null, primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE impact_assessment (risk_score integer not null, affected_node_id bigint, created_at datetime(6), event_id bigint not null, id bigint not null auto_increment, trip_id bigint not null, description varchar(255), impact_level enum ('MINOR','MODERATE','NONE','SEVERE'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE itinerary_node (cost decimal(38,2), latitude float(53), longitude float(53), sequence_order integer not null, id bigint not null auto_increment, parent_id bigint, planned_end datetime(6), planned_start datetime(6), trip_id bigint not null, name varchar(255), place_name varchar(255), node_type enum ('ATTRACTION','LODGING','MEAL','OTHER','TRANSPORT'), status enum ('AFFECTED','CANCELLED','CONFIRMED','PLANNED','REPLACED'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE member_constraint (available_from date, available_to date, max_budget decimal(38,2), id bigint not null auto_increment, member_id bigint not null, fitness_level enum ('HIGH','LOW','MEDIUM'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE member_constraint_accessibility_needs (member_constraint_id bigint not null, accessibility_needs varchar(255)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE member_constraint_dietary_needs (member_constraint_id bigint not null, dietary_needs varchar(255)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE member_constraint_must_visit_places (member_constraint_id bigint not null, must_visit_places varchar(255)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE node_candidate_vote (latitude float(53), longitude float(53), id bigint not null auto_increment, member_id bigint not null, node_change_id bigint not null, voted_at datetime(6), comment varchar(255), place_name varchar(255), choice enum ('ABSTAIN','CANDIDATE','KEEP_PLAN'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE node_change (applied bit not null, new_cost decimal(38,2), new_latitude float(53), new_longitude float(53), prev_cost decimal(38,2), prev_latitude float(53), prev_longitude float(53), id bigint not null auto_increment, new_end datetime(6), new_start datetime(6), original_node_id bigint, plan_id bigint not null, prev_end datetime(6), prev_start datetime(6), version bigint not null, new_place_name varchar(255), note varchar(255), prev_name varchar(255), prev_place_name varchar(255), change_type enum ('ADD','REMOVE','REPLACE','RESCHEDULE'), prev_status enum ('AFFECTED','CANCELLED','CONFIRMED','PLANNED','REPLACED'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE node_change_candidate (cost decimal(38,2), distance_km float(53) not null, indoor bit not null, latitude float(53) not null, longitude float(53) not null, position integer not null, rating float(53), review_count integer, id bigint not null auto_increment, node_change_id bigint not null, address varchar(512), highlights varchar(512), image varchar(512), reason varchar(512), category varchar(255), place_name varchar(255), source varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE node_note (author_id bigint not null, created_at datetime(6) not null, id bigint not null auto_increment, node_id bigint not null, content TEXT not null, primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE outbox_message (attempt_count integer not null, created_at datetime(6), id bigint not null auto_increment, next_attempt_at datetime(6), updated_at datetime(6), last_error varchar(1000), exchange_name varchar(255), payload TEXT, routing_key varchar(255), status enum ('FAILED','PENDING','SENDING','SENT'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE plan_vote (id bigint not null auto_increment, member_id bigint not null, plan_id bigint not null, version bigint not null, voted_at datetime(6), comment varchar(255), choice enum ('ABSTAIN','APPROVE','REJECT'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE route (cost decimal(38,2), distance_km float(53), duration_minutes integer not null, from_node_id bigint, id bigint not null auto_increment, to_node_id bigint, trip_id bigint not null, transport_mode enum ('DRIVE','FLIGHT','TRAIN','TRANSIT','WALK'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE travel_group (room_code varchar(7) not null, created_at datetime(6), id bigint not null auto_increment, owner_user_id bigint not null, description varchar(255), name varchar(255) not null, primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE travel_guide (days integer not null, price decimal(38,2), rating float(53) not null, reviews integer not null, saves integer not null, author_id bigint not null, created_at datetime(6), id bigint not null auto_increment, trip_id bigint, city varchar(255), cover varchar(255), description varchar(255), theme varchar(255), title varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE travel_guide_saved_by (saved_by bigint, travel_guide_id bigint not null) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE travel_guide_tags (travel_guide_id bigint not null, tags varchar(255)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE trip (end_date date, start_date date, total_budget decimal(38,2), created_at datetime(6), group_id bigint not null, id bigint not null auto_increment, version bigint not null, title varchar(255), status enum ('CANCELLED','COMPLETED','DRAFT','ONGOING','PLANNED'), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE trip_expense (amount decimal(38,2), created_at datetime(6), id bigint not null auto_increment, payer_id bigint not null, trip_id bigint not null, category varchar(255), label varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE user_notification (is_read bit, created_at datetime(6), id bigint not null auto_increment, recipient_id bigint not null, trip_id bigint, detail varchar(255), title varchar(255), type varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
CREATE TABLE users (admin bit not null, id bigint not null auto_increment, email varchar(255) not null, name varchar(255) not null, password varchar(255) not null, phone varchar(255), primary key (id)) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;
ALTER TABLE friendships ADD CONSTRAINT UK6whjqep1tn7y88ds8ja3xtaey UNIQUE (requester_id, addressee_id);
ALTER TABLE idempotency_record ADD CONSTRAINT uk_idempotency_scope UNIQUE (user_id, endpoint, idem_key);
ALTER TABLE member_constraint ADD CONSTRAINT UKm25hnmbbem2ap90mvgapy1cv9 UNIQUE (member_id);
ALTER TABLE node_candidate_vote ADD CONSTRAINT UKtlaoaj7xbarlykxol5fy2yyq0 UNIQUE (node_change_id, member_id);
ALTER TABLE node_change_candidate ADD CONSTRAINT UKeq8iolmqk8wvxa5pfbt0oh3aa UNIQUE (node_change_id, place_name);
CREATE INDEX idx_outbox_due on outbox_message (status, next_attempt_at, created_at);
ALTER TABLE plan_vote ADD CONSTRAINT UKkii9iett62f38if2x64hglou UNIQUE (plan_id, member_id);
ALTER TABLE travel_group ADD CONSTRAINT UK3xwfoc2irimwg6f38l9btaw4g UNIQUE (room_code);
ALTER TABLE users ADD CONSTRAINT UK6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email);
ALTER TABLE alternative_plan ADD CONSTRAINT FKssg90k1ycjsxnondb915jiy8y FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE change_log ADD CONSTRAINT FK3xuu5o0m8w9fp9k0923hsrnb6 FOREIGN KEY (related_plan_id) REFERENCES alternative_plan (id);
ALTER TABLE change_log ADD CONSTRAINT FKe9qt8y5x4k6m4clradn9m6e8c FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE chat_message ADD CONSTRAINT FKkxe2b8q35d0baph3krucvraif FOREIGN KEY (conversation_id) REFERENCES conversation (id);
ALTER TABLE chat_message ADD CONSTRAINT FK5f82aoyy0jiwpj08qapfrxbh6 FOREIGN KEY (sender_id) REFERENCES users (id);
ALTER TABLE conversation ADD CONSTRAINT FKoltfi1kvjwsqxagdhq6t0rua5 FOREIGN KEY (group_id) REFERENCES travel_group (id);
ALTER TABLE conversation ADD CONSTRAINT FKne6npjdbkmt1redcdxu4bgd4p FOREIGN KEY (usera_id) REFERENCES users (id);
ALTER TABLE conversation ADD CONSTRAINT FK1dh6ursb2yecivntneug1j6jk FOREIGN KEY (userb_id) REFERENCES users (id);
ALTER TABLE discussion_post ADD CONSTRAINT FKpivaitkamapmsmqnvitxrnhp1 FOREIGN KEY (author_id) REFERENCES users (id);
ALTER TABLE discussion_post ADD CONSTRAINT FK5coewe6mgbgpnwl006622sr69 FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE discussion_post_liked_by ADD CONSTRAINT FKrco5ye5r0q4iyu4hievaumj2o FOREIGN KEY (discussion_post_id) REFERENCES discussion_post (id);
ALTER TABLE friendships ADD CONSTRAINT FKeq5r8dvxs43wkt7or9pdno9av FOREIGN KEY (addressee_id) REFERENCES users (id);
ALTER TABLE friendships ADD CONSTRAINT FKas6bp8so5n3pfcqtfxt72e1ii FOREIGN KEY (requester_id) REFERENCES users (id);
ALTER TABLE group_member ADD CONSTRAINT FK7bv2jt8whrmdbn68k8rum638w FOREIGN KEY (group_id) REFERENCES travel_group (id);
ALTER TABLE group_member ADD CONSTRAINT FKfanwu738tcegh6u9uf7jrnn27 FOREIGN KEY (user_id) REFERENCES users (id);
ALTER TABLE guide_comment ADD CONSTRAINT FKfpl9abmq390cagxxchyop26g FOREIGN KEY (author_id) REFERENCES users (id);
ALTER TABLE guide_comment ADD CONSTRAINT FKetuwj1pyx618labbeg5vphck7 FOREIGN KEY (guide_id) REFERENCES travel_guide (id);
ALTER TABLE guide_template_node ADD CONSTRAINT FKq8le9kxsjbbuu7fxdvxdxvmvo FOREIGN KEY (guide_id) REFERENCES travel_guide (id);
ALTER TABLE impact_assessment ADD CONSTRAINT FKgihoma59v6gsa0iddm2roqfoi FOREIGN KEY (affected_node_id) REFERENCES itinerary_node (id);
ALTER TABLE impact_assessment ADD CONSTRAINT FKnwqvhby1ikgbbltra4r4wekl4 FOREIGN KEY (event_id) REFERENCES external_event (id);
ALTER TABLE impact_assessment ADD CONSTRAINT FKangvhvcc4sina61s7uh6y4bf9 FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE itinerary_node ADD CONSTRAINT FKnd7xcalh55gvwvh364xga1d58 FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE member_constraint ADD CONSTRAINT FK8iqwouxp7nbms8017sciduior FOREIGN KEY (member_id) REFERENCES group_member (id);
ALTER TABLE member_constraint_accessibility_needs ADD CONSTRAINT FK1d45v37q6iqt1ajsxdi3wielk FOREIGN KEY (member_constraint_id) REFERENCES member_constraint (id);
ALTER TABLE member_constraint_dietary_needs ADD CONSTRAINT FKstscut2urs1i464o6y80fndw FOREIGN KEY (member_constraint_id) REFERENCES member_constraint (id);
ALTER TABLE member_constraint_must_visit_places ADD CONSTRAINT FK98b8mtusrif8ffnawbvwg9oft FOREIGN KEY (member_constraint_id) REFERENCES member_constraint (id);
ALTER TABLE node_candidate_vote ADD CONSTRAINT FKiitinfoqemhcykypu6uuee9u1 FOREIGN KEY (member_id) REFERENCES group_member (id);
ALTER TABLE node_candidate_vote ADD CONSTRAINT FKk0kux0rrag1b3o1682r2dl162 FOREIGN KEY (node_change_id) REFERENCES node_change (id);
ALTER TABLE node_change ADD CONSTRAINT FKnuex24rc1i9x3o3fk1s7y1u4o FOREIGN KEY (original_node_id) REFERENCES itinerary_node (id);
ALTER TABLE node_change ADD CONSTRAINT FK72m6k7nhi3t39m80ekcfmorwm FOREIGN KEY (plan_id) REFERENCES alternative_plan (id);
ALTER TABLE node_change_candidate ADD CONSTRAINT FKlkglt01hocwvv5ektfwmobo3m FOREIGN KEY (node_change_id) REFERENCES node_change (id);
ALTER TABLE node_note ADD CONSTRAINT FKarl4kajigofe2tgx78novgcax FOREIGN KEY (author_id) REFERENCES users (id);
ALTER TABLE node_note ADD CONSTRAINT FKskk1hk4ov3v9ep3dag4l14xp FOREIGN KEY (node_id) REFERENCES itinerary_node (id);
ALTER TABLE plan_vote ADD CONSTRAINT FKhitibo4mt8dqaoulfdcop6fvp FOREIGN KEY (member_id) REFERENCES group_member (id);
ALTER TABLE plan_vote ADD CONSTRAINT FKkn19udrf6x5e6nxtyukeavm52 FOREIGN KEY (plan_id) REFERENCES alternative_plan (id);
ALTER TABLE route ADD CONSTRAINT FK9h4d7vtwmcj7afudwtem3v20n FOREIGN KEY (from_node_id) REFERENCES itinerary_node (id);
ALTER TABLE route ADD CONSTRAINT FK4919y6tv2blirk4io45jxtjng FOREIGN KEY (to_node_id) REFERENCES itinerary_node (id);
ALTER TABLE route ADD CONSTRAINT FKo73m0oh4sidduaj95xugu1pru FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE travel_group ADD CONSTRAINT FKftovgxwh9lxehweqxreds4sy FOREIGN KEY (owner_user_id) REFERENCES users (id);
ALTER TABLE travel_guide ADD CONSTRAINT FKc2j8rkrb1skipmi7mhdnnskli FOREIGN KEY (author_id) REFERENCES users (id);
ALTER TABLE travel_guide_saved_by ADD CONSTRAINT FKpigd39yp2cj1cwyfx00odtww5 FOREIGN KEY (travel_guide_id) REFERENCES travel_guide (id);
ALTER TABLE travel_guide_tags ADD CONSTRAINT FK3dlp16ei2wjj16a7rhcxiwvsh FOREIGN KEY (travel_guide_id) REFERENCES travel_guide (id);
ALTER TABLE trip ADD CONSTRAINT FKfcxkwsvnyi04oumna50uyb4cv FOREIGN KEY (group_id) REFERENCES travel_group (id);
ALTER TABLE trip_expense ADD CONSTRAINT FKowqebaf7wps60pu00uf56v9n7 FOREIGN KEY (payer_id) REFERENCES users (id);
ALTER TABLE trip_expense ADD CONSTRAINT FKq8yh8as9p8kwdki83nr289jtm FOREIGN KEY (trip_id) REFERENCES trip (id);
ALTER TABLE user_notification ADD CONSTRAINT FKexd8htgvfaw9oqumjtpcxgijq FOREIGN KEY (recipient_id) REFERENCES users (id);
ALTER TABLE user_notification ADD CONSTRAINT FKa25xhcq0di9nbl0d4nsb47frl FOREIGN KEY (trip_id) REFERENCES trip (id);

CREATE TABLE trip_monitor_lock (
  trip_id BIGINT NOT NULL,
  owner VARCHAR(64) NOT NULL,
  fence BIGINT NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  PRIMARY KEY (trip_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE UNIQUE INDEX uk_external_event_idempotency
  ON external_event (source, place_name, start_time, trip_id);
CREATE INDEX idx_external_event_trip_end
  ON external_event (trip_id, end_time);
CREATE INDEX idx_impact_assessment_trip
  ON impact_assessment (trip_id);
CREATE INDEX idx_alternative_plan_trip_status
  ON alternative_plan (trip_id, archived, status);
CREATE INDEX idx_idempotency_lease
  ON idempotency_record (status, lease_until);

SET FOREIGN_KEY_CHECKS = 1;
