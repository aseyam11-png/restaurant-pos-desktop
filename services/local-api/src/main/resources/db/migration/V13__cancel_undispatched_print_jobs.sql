ALTER TABLE print_jobs
    DROP CONSTRAINT IF EXISTS print_jobs_status_check;

ALTER TABLE print_jobs
    ADD CONSTRAINT ck_print_jobs_status
    CHECK (status IN ('QUEUED', 'DISPATCHED', 'PRINTED', 'FAILED', 'CANCELLED'));

UPDATE print_jobs jobs
SET status = 'CANCELLED',
    last_error = 'Order was cancelled before print dispatch'
FROM orders
WHERE orders.id = jobs.order_id
  AND orders.preparation_status = 'CANCELLED'
  AND jobs.status IN ('QUEUED', 'FAILED');
