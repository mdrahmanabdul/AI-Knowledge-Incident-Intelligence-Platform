# On-Call Handbook (Payments SRE)

## Your shift
- Shifts are one week, handover every Monday at 11:00 IST.
- Acknowledge pages within 5 minutes. If you cannot, the page escalates to the secondary.

## Severity levels
- SEV-1: payments failing for many customers, or money at risk. Start a bridge call, page the incident commander.
- SEV-2: partial impact (one product, one bank). Incident channel, update every 30 minutes.
- SEV-3: degraded but working. Ticket, fix in business hours.

## First five minutes of any page
1. Acknowledge the page.
2. Check recent deployments and config changes.
3. Open the dashboard linked in the alert.
4. Post a first update in #payments-incidents, even if you know nothing yet.

## After the incident
Write a blameless postmortem within 3 working days for SEV-1 and SEV-2.
