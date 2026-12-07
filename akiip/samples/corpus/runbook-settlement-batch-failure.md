# Settlement Batch Failure

The nightly RuPay settlement batch runs at 23:00 IST and must finish before 01:30 IST.

## Alert
`alert: SettlementBatchFailed` or `alert: SettlementBatchLate` (not finished by 01:00 IST).

## Step 1: find the failed stage
The batch has three stages: EXTRACT, NET, POST. The job log names the failed stage, for example `stage=NET status=FAILED error code SET-4102`.

## Step 2: stage-specific fixes
- EXTRACT fails with SET-4101: the switch export file is missing. Ask the switch team to re-export; then rerun from EXTRACT.
- NET fails with SET-4102: totals do not balance. Do NOT force the batch. Run the reconciliation report and involve Finance.
- POST fails with SET-4103: the bank SFTP upload failed. Retry the upload twice. If it still fails, upload manually through the bank portal and record it in the incident ticket.

## Step 3: rerun
`settlement-cli rerun --date <yyyy-mm-dd> --from <stage>`. Reruns are idempotent per stage.

## Escalation
If the batch cannot finish by 01:30 IST, inform the Finance duty manager; late settlement has regulatory reporting impact.
