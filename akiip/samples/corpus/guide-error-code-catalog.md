# Error Code Catalog

Error codes are returned in the `errorCode` field of API errors and written to logs.

## Payments (PAY)
| Code | HTTP | Meaning |
|---|---|---|
| PAY-4041 | 404 | Unknown payment id |
| PAY-4091 | 409 | Idempotency key reused with a different request |
| PAY-4092 | 409 | Payment no longer pending |
| PAY-4221 | 422 | Validation failed |

## Refunds (REF)
| Code | HTTP | Meaning |
|---|---|---|
| REF-4091 | 409 | Duplicate refund |
| REF-4221 | 422 | Amount exceeds captured amount |

## Infrastructure (ERR, DB, SET)
| Code | HTTP | Meaning |
|---|---|---|
| ERR-1042 | 504 | Upstream switch timeout |
| DB-5003 | 503 | Database connection pool exhausted |
| SET-4101 | - | Settlement export file missing |
| SET-4102 | - | Settlement totals do not balance |
| SET-4103 | - | Bank SFTP upload failed |

Issuer response code U30 means the issuer did not answer in time; it usually appears together with ERR-1042.
