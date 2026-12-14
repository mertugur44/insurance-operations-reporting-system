CREATE TABLE monthly_summary_refresh (
    month_start DATE PRIMARY KEY,
    refreshed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_monthly_refresh_month CHECK (month_start = TRUNC(month_start, 'MM'))
);
