INSERT INTO accounts(id,public_code,status) VALUES (1,'AC000000001','ACTIVE'),(2,'AC000000002','ACTIVE');
INSERT INTO crews(id,public_code,name,status,crew_pin,crew_pin_hash) VALUES (10,'CR000000010','첫 크루','ACTIVE','1234','test'),(20,'CR000000020','다른 크루','ACTIVE','1234','test');
-- Crews may exist without configuring a season house or making reservations.
INSERT INTO crews(id,public_code,name,status,crew_pin,crew_pin_hash) VALUES
 (30,'CR000000030','Unconfigured active crew','ACTIVE','1234','test'),
 (40,'CR000000040','Unconfigured inactive crew','INACTIVE','1234','test');
INSERT INTO season_house_policies(crew_id,is_active,daily_capacity,capacity_limited,teaching_enabled,open_day_of_week,open_time_kst,open_offset_days,booking_window_days,window_count_version,cancel_cutoff_day_offset,cancel_cutoff_time_kst,guest_enabled,guest_approval_mode,guest_daily_capacity,guest_per_night_fee_krw,updated_by_account_id) VALUES
 (10,1,12,1,1,NULL,NULL,0,7,2,-7,'23:59:00',1,'INVITE_WITH_MANAGER_APPROVAL',3,25000,1),
 (20,0,8,0,0,'FRIDAY','18:00:00',14,366,1,1,'02:00:00',0,'INVITE_REQUIRED',NULL,18000,2);
INSERT INTO crew_memberships(id,account_id,crew_id,role,status,joined_at) VALUES(100,1,10,'CREW_CAPTAIN','ACTIVE','2026-10-01'),(200,2,20,'CREW_MEMBER','ACTIVE','2026-10-01');
INSERT INTO member_season_passes(id,membership_id,name,starts_on,ends_on,total_nights,per_night_fee_krw,updated_by_account_id) VALUES(300,100,'상주권','2026-10-01','2027-04-01',NULL,0,1);
INSERT INTO reservation_days(id,crew_id,reservation_date) VALUES(400,10,'2026-12-20'),(401,20,'2026-12-20');
INSERT INTO reservations(id,public_code,reservation_day_id,participant_account_id,requested_by_account_id,member_season_pass_id,status,manager_memo,stay_completed,confirmed_at) VALUES(500,'RS000000500',400,1,1,300,'CONFIRMED','유지할 메모',1,'2026-12-01');
INSERT INTO reservations(id,public_code,reservation_day_id,participant_account_id,requested_by_account_id,status,waitlist_position,waiting_at) VALUES(501,'RS000000501',401,2,2,'WAITING',1,'2026-12-01');
INSERT INTO guests(id,public_code,name,normalized_phone_number,phone_verified_at) VALUES(600,'GU000000600','게스트','+821012345678','2026-12-01');
INSERT INTO reservations(id,public_code,reservation_day_id,guest_id,requested_by_account_id,status) VALUES(502,'RS000000502',400,600,1,'CANCELED');
INSERT INTO stay_charges(id,charge_kind,reservation_id,amount_krw,payment_status,depositor_name,note) VALUES(700,'STAY_USAGE_FEE',500,25000,'PAID','입금자','보존할 정산');
INSERT INTO crew_member_manager_notes(id,membership_id,category,penalty_delta,content,author_account_id) VALUES(800,100,'CLEANING',1,'보존할 운영 메모',1);
INSERT INTO notification_messages(id,public_code,type,sender_type,sender_account_id,context_crew_id,context_date,title,body,published_at)
 VALUES(900,'NM000000900','STAY_ANNOUNCEMENT','MANAGER',1,10,'2026-12-20','보존할 알림','보존할 알림 내용','2026-12-01');
