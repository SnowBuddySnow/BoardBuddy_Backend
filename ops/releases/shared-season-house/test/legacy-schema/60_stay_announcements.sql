-- Immutable recipient snapshots are held by notification_account_targets.
CREATE TABLE `stay_announcements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `crew_id` bigint NOT NULL,
  `stay_date` date NOT NULL,
  `request_key` varchar(80) COLLATE utf8mb4_unicode_ci NOT NULL,
  `notification_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_stay_announcement_request` (`crew_id`,`request_key`),
  UNIQUE KEY `uq_stay_announcement_notification` (`notification_id`),
  KEY `idx_stay_announcements_date` (`crew_id`,`stay_date`,`id`),
  CONSTRAINT `fk_stay_announcement_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`),
  CONSTRAINT `fk_stay_announcement_notification` FOREIGN KEY (`notification_id`) REFERENCES `notification_messages` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
