DROP INDEX idx_crews_kusbf_associated ON crews;

ALTER TABLE crews
    DROP COLUMN is_kusbf_associated;
