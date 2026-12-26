"""
Deterministic, idempotent CircleUp Phase 4 demo dataset seeder.

Seeds realistic, clearly tagged `[Demo]` records for development demonstrations across:
  - expense_db (expenses with EQUAL/CUSTOM/PERCENTAGE splits, shares, adjustment, settlement)
  - media_db + MinIO (valid sample PNGs, SMALL/MEDIUM/LARGE thumbnails, album, storage quota)
  - admin_db (PENDING, UNDER_REVIEW, and APPROVED reports, moderation history, audit logs)

Safety properties:
  - Deterministic UUIDs (d4000000-0000-4000-8000-*) with ON CONFLICT DO NOTHING semantics.
  - Preserves all real/user-created records on startup, restart, and --reset.
  - Maintains strict per-service database boundaries (three separate DB connections).
  - Never uses production secrets or disables backend validation.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import logging
import os
import sys
import uuid
from datetime import datetime, timezone
from typing import Any

import psycopg
from minio import Minio
from minio.error import S3Error
from PIL import Image, ImageDraw

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s demo-seed : %(message)s")
logger = logging.getLogger("demo-seed")

DEMO_GROUP_ID = "11111111-1111-4111-8111-111111111111"
USER_ALICE = "dev-user-alice"
USER_BOB = "dev-user-bob"
USER_CAROL = "dev-user-carol"
USER_OUTSIDER = "dev-user-outsider"

# Deterministic Expense IDs
EXP_DINNER_ID = "d4000000-0000-4000-8000-000000000001"
EXP_SCOOTER_ID = "d4000000-0000-4000-8000-000000000002"
EXP_HOTEL_ID = "d4000000-0000-4000-8000-000000000003"
ADJ_DINNER_ID = "d4000000-0000-4000-8000-000000000011"
SET_PAYMENT_ID = "d4000000-0000-4000-8000-000000000021"

# Deterministic Media & Album IDs
MEDIA_SUNSET_ID = "d4000000-0000-4000-8000-000000000101"
MEDIA_RECEIPT_ID = "d4000000-0000-4000-8000-000000000102"
SESSION_SUNSET_ID = "d4000000-0000-4000-8000-000000000111"
SESSION_RECEIPT_ID = "d4000000-0000-4000-8000-000000000112"
ALBUM_TRIP_ID = "d4000000-0000-4000-8000-000000000121"

MEDIA_SUNSET_ORIG_KEY = f"groups/{DEMO_GROUP_ID}/originals/demo-harbor-sunset-0101.png"
MEDIA_RECEIPT_ORIG_KEY = f"groups/{DEMO_GROUP_ID}/originals/demo-receipt-baga-0102.png"

# Deterministic Admin Report IDs
REPORT_PENDING_ID = "d4000000-0000-4000-8000-000000000201"
REPORT_REVIEW_ID = "d4000000-0000-4000-8000-000000000202"
REPORT_APPROVED_ID = "d4000000-0000-4000-8000-000000000203"

DEMO_EXPENSE_IDS = [EXP_DINNER_ID, EXP_SCOOTER_ID, EXP_HOTEL_ID]
DEMO_ADJUSTMENT_IDS = [ADJ_DINNER_ID]
DEMO_SETTLEMENT_IDS = [SET_PAYMENT_ID]
DEMO_MEDIA_IDS = [MEDIA_SUNSET_ID, MEDIA_RECEIPT_ID]
DEMO_SESSION_IDS = [SESSION_SUNSET_ID, SESSION_RECEIPT_ID]
DEMO_ALBUM_IDS = [ALBUM_TRIP_ID]
DEMO_REPORT_IDS = [REPORT_PENDING_ID, REPORT_REVIEW_ID, REPORT_APPROVED_ID]

NOW_BASE = datetime(2026, 12, 24, 19, 30, tzinfo=timezone.utc)


def det_uuid(name: str) -> str:
    return str(uuid.uuid5(uuid.UUID("d4000000-0000-4000-8000-000000000999"), name))


def build_demo_png_and_thumbnails(
    variant_seed: int,
) -> tuple[bytes, int, int, str, dict[str, tuple[bytes, int, int]]]:
    width, height = 800, 600
    img = Image.new("RGB", (width, height), (239, 234, 226))
    draw = ImageDraw.Draw(img)

    if variant_seed == 1:
        # Harbor sunset stylized graphic
        draw.rectangle([0, 0, width, 340], fill=(14, 116, 144))
        draw.ellipse([290, 140, 510, 360], fill=(245, 158, 11))
        draw.rectangle([0, 340, width, height], fill=(0, 128, 105))
        draw.rectangle([0, 390, width, 420], fill=(16, 185, 129))
    else:
        # Crisp itemized receipt graphic
        draw.rectangle([140, 50, 660, 550], fill=(255, 255, 255), outline=(209, 215, 219), width=4)
        draw.rectangle([140, 50, 660, 125], fill=(0, 128, 105))
        for row_idx in range(6):
            y = 165 + row_idx * 55
            draw.rectangle([190, y, 470, y + 18], fill=(84, 101, 111))
            draw.rectangle([520, y, 610, y + 18], fill=(0, 128, 105))

    orig_buf = io.BytesIO()
    img.save(orig_buf, format="PNG")
    orig_bytes = orig_buf.getvalue()
    sha256_hex = hashlib.sha256(orig_bytes).hexdigest()

    thumbs: dict[str, tuple[bytes, int, int]] = {}
    for variant_name, max_dim in (("SMALL", 200), ("MEDIUM", 600), ("LARGE", 800)):
        copy_img = img.copy()
        copy_img.thumbnail((max_dim, max_dim))
        t_buf = io.BytesIO()
        copy_img.save(t_buf, format="PNG")
        thumbs[variant_name] = (t_buf.getvalue(), copy_img.width, copy_img.height)

    return orig_bytes, width, height, sha256_hex, thumbs


def get_db_conn(db_name: str) -> psycopg.Connection[Any]:
    host = os.environ.get("DB_HOST", "postgres")
    port = int(os.environ.get("DB_PORT", "5432"))
    user = os.environ["DB_USERNAME"]
    password = os.environ["DB_PASSWORD"]
    return psycopg.connect(host=host, port=port, dbname=db_name, user=user, password=password)


def get_minio_client() -> tuple[Minio, str]:
    endpoint = os.environ.get("MINIO_ENDPOINT", "http://minio:9000").strip()
    secure = endpoint.startswith("https://")
    host_port = endpoint.replace("https://", "").replace("http://", "").rstrip("/")
    access_key = os.environ["MINIO_ACCESS_KEY"]
    secret_key = os.environ["MINIO_SECRET_KEY"]
    bucket = os.environ.get("MINIO_BUCKET", "circleup-media")
    client = Minio(host_port, access_key=access_key, secret_key=secret_key, secure=secure)
    return client, bucket


def ensure_minio_object(client: Minio, bucket: str, key: str, data: bytes, content_type: str) -> None:
    try:
        client.stat_object(bucket, key)
        return
    except S3Error as exc:
        if exc.code not in ("NoSuchKey", "NoSuchObject", "NoSuchBucket"):
            raise
    client.put_object(
        bucket_name=bucket,
        object_name=key,
        data=io.BytesIO(data),
        length=len(data),
        content_type=content_type,
    )


def seed_expense_db() -> None:
    with get_db_conn(os.environ.get("EXPENSE_DB_NAME", "expense_db")) as conn:
        with conn.cursor() as cur:
            expenses = [
                (
                    EXP_DINNER_ID,
                    DEMO_GROUP_ID,
                    USER_ALICE,
                    "[Demo] Welcome seafood dinner at Baga",
                    4000,
                    "USD",
                    USER_ALICE,
                    "ACTIVE",
                    "2026-12-24T19:30:00Z",
                ),
                (
                    EXP_SCOOTER_ID,
                    DEMO_GROUP_ID,
                    USER_BOB,
                    "[Demo] Scooter rental & fuel",
                    3000,
                    "USD",
                    USER_BOB,
                    "ACTIVE",
                    "2026-12-25T11:15:00Z",
                ),
                (
                    EXP_HOTEL_ID,
                    DEMO_GROUP_ID,
                    USER_ALICE,
                    "[Demo] Beachfront hotel deposit",
                    10000,
                    "USD",
                    USER_ALICE,
                    "ACTIVE",
                    "2026-12-25T16:45:00Z",
                ),
            ]
            for row in expenses:
                cur.execute(
                    """
                    INSERT INTO expenses (
                        id, group_id, payer_user_id, description, amount_minor,
                        currency, created_by, status, created_at
                    ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    row,
                )

            participants = [
                (det_uuid("exp1-p-alice"), EXP_DINNER_ID, USER_ALICE, "PAYER", "2026-12-24T19:30:00Z"),
                (det_uuid("exp1-p-bob"), EXP_DINNER_ID, USER_BOB, "PARTICIPANT", "2026-12-24T19:30:00Z"),
                (det_uuid("exp2-p-bob"), EXP_SCOOTER_ID, USER_BOB, "PAYER", "2026-12-25T11:15:00Z"),
                (det_uuid("exp2-p-alice"), EXP_SCOOTER_ID, USER_ALICE, "PARTICIPANT", "2026-12-25T11:15:00Z"),
                (det_uuid("exp3-p-alice"), EXP_HOTEL_ID, USER_ALICE, "PAYER", "2026-12-25T16:45:00Z"),
                (det_uuid("exp3-p-bob"), EXP_HOTEL_ID, USER_BOB, "PARTICIPANT", "2026-12-25T16:45:00Z"),
            ]
            for row in participants:
                cur.execute(
                    """
                    INSERT INTO expense_participants (id, expense_id, user_id, role, created_at)
                    VALUES (%s, %s, %s, %s, %s)
                    ON CONFLICT (expense_id, user_id) DO NOTHING
                    """,
                    row,
                )

            shares = [
                (det_uuid("exp1-s-alice"), EXP_DINNER_ID, USER_ALICE, 2000, "EQUAL", None),
                (det_uuid("exp1-s-bob"), EXP_DINNER_ID, USER_BOB, 2000, "EQUAL", None),
                (det_uuid("exp2-s-bob"), EXP_SCOOTER_ID, USER_BOB, 1800, "CUSTOM", None),
                (det_uuid("exp2-s-alice"), EXP_SCOOTER_ID, USER_ALICE, 1200, "CUSTOM", None),
                (det_uuid("exp3-s-alice"), EXP_HOTEL_ID, USER_ALICE, 6000, "PERCENTAGE", 6000),
                (det_uuid("exp3-s-bob"), EXP_HOTEL_ID, USER_BOB, 4000, "PERCENTAGE", 4000),
            ]
            for row in shares:
                cur.execute(
                    """
                    INSERT INTO expense_shares (
                        id, expense_id, user_id, share_minor, split_type, percentage_basis_points
                    ) VALUES (%s, %s, %s, %s, %s, %s)
                    ON CONFLICT (expense_id, user_id) DO NOTHING
                    """,
                    row,
                )

            cur.execute(
                """
                INSERT INTO expense_adjustments (
                    id, expense_id, reason, amount_delta_minor, created_by, created_at
                ) VALUES (%s, %s, %s, %s, %s, %s)
                ON CONFLICT (id) DO NOTHING
                """,
                (
                    ADJ_DINNER_ID,
                    EXP_DINNER_ID,
                    "[Demo] Added service gratuity",
                    400,
                    USER_ALICE,
                    "2026-12-24T20:10:00Z",
                ),
            )
            for row in (
                (det_uuid("adj1-s-alice"), ADJ_DINNER_ID, USER_ALICE, 200),
                (det_uuid("adj1-s-bob"), ADJ_DINNER_ID, USER_BOB, 200),
            ):
                cur.execute(
                    """
                    INSERT INTO expense_adjustment_shares (id, adjustment_id, user_id, share_delta_minor)
                    VALUES (%s, %s, %s, %s)
                    ON CONFLICT (adjustment_id, user_id) DO NOTHING
                    """,
                    row,
                )

            cur.execute(
                """
                INSERT INTO settlements (
                    id, group_id, from_user_id, to_user_id, amount_minor,
                    currency, status, created_by, created_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
                ON CONFLICT (id) DO NOTHING
                """,
                (
                    SET_PAYMENT_ID,
                    DEMO_GROUP_ID,
                    USER_BOB,
                    USER_ALICE,
                    1500,
                    "USD",
                    "RECORDED",
                    USER_BOB,
                    "2026-12-25T20:10:00Z",
                ),
            )

            audit_rows = [
                (det_uuid("exp-aud-1"), USER_ALICE, "EXPENSE_CREATED", EXP_DINNER_ID, "[Demo] Seeded equal split expense", {"groupId": DEMO_GROUP_ID, "splitType": "EQUAL"}),
                (det_uuid("exp-aud-2"), USER_ALICE, "EXPENSE_ADJUSTED", EXP_DINNER_ID, "[Demo] Seeded gratuity adjustment", {"groupId": DEMO_GROUP_ID, "amountDeltaMinor": 400}),
                (det_uuid("exp-aud-3"), USER_BOB, "EXPENSE_CREATED", EXP_SCOOTER_ID, "[Demo] Seeded custom split expense", {"groupId": DEMO_GROUP_ID, "splitType": "CUSTOM"}),
                (det_uuid("exp-aud-4"), USER_ALICE, "EXPENSE_CREATED", EXP_HOTEL_ID, "[Demo] Seeded percentage split expense", {"groupId": DEMO_GROUP_ID, "splitType": "PERCENTAGE"}),
                (det_uuid("exp-aud-5"), USER_BOB, "SETTLEMENT_RECORDED", SET_PAYMENT_ID, "[Demo] Seeded partial settlement", {"groupId": DEMO_GROUP_ID, "amountMinor": 1500}),
            ]
            for aud_id, actor, action, target_id, reason, meta in audit_rows:
                cur.execute(
                    """
                    INSERT INTO expense_audit_log (id, actor_user_id, action, target_id, reason, metadata)
                    VALUES (%s, %s, %s, %s, %s, %s::jsonb)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    (aud_id, actor, action, target_id, reason, json.dumps(meta)),
                )
        conn.commit()
    logger.info("expense_db demo seed ensured (3 expenses, 1 adjustment, 1 settlement)")


def seed_media_db_and_minio() -> None:
    minio_client, bucket = get_minio_client()
    if not minio_client.bucket_exists(bucket):
        minio_client.make_bucket(bucket)

    samples = [
        (
            MEDIA_SUNSET_ID,
            SESSION_SUNSET_ID,
            USER_ALICE,
            MEDIA_SUNSET_ORIG_KEY,
            "demo-harbor-sunset.png",
            "[Demo] Harbor sunset after group dinner",
            "2026-12-25T18:20:00Z",
            1,
        ),
        (
            MEDIA_RECEIPT_ID,
            SESSION_RECEIPT_ID,
            USER_BOB,
            MEDIA_RECEIPT_ORIG_KEY,
            "demo-receipt-baga.png",
            "[Demo] Itemized seafood dinner receipt",
            "2026-12-25T20:40:00Z",
            2,
        ),
    ]

    with get_db_conn(os.environ.get("MEDIA_DB_NAME", "media_db")) as conn:
        with conn.cursor() as cur:
            newly_added_bytes = 0
            newly_added_assets = 0

            for (
                media_id,
                session_id,
                uploader,
                orig_key,
                filename,
                caption,
                created_iso,
                seed_variant,
            ) in samples:
                orig_bytes, width, height, sha256_hex, thumbs = build_demo_png_and_thumbnails(seed_variant)
                ensure_minio_object(minio_client, bucket, orig_key, orig_bytes, "image/png")

                cur.execute(
                    """
                    INSERT INTO media_assets (
                        id, group_id, uploaded_by, object_key, bucket_name, original_filename,
                        content_type, size_bytes, checksum_sha256, width, height, caption,
                        status, scan_status, scan_result, scan_attempts, scanned_at,
                        created_at, updated_at
                    ) VALUES (
                        %s, %s, %s, %s, %s, %s,
                        'image/png', %s, %s, %s, %s, %s,
                        'READY', 'CLEAN', 'OK', 1, %s,
                        %s, %s
                    )
                    ON CONFLICT (id) DO NOTHING
                    RETURNING id
                    """,
                    (
                        media_id,
                        DEMO_GROUP_ID,
                        uploader,
                        orig_key,
                        bucket,
                        filename,
                        len(orig_bytes),
                        sha256_hex,
                        width,
                        height,
                        caption,
                        created_iso,
                        created_iso,
                        created_iso,
                    ),
                )
                if cur.fetchone() is not None:
                    newly_added_bytes += len(orig_bytes)
                    newly_added_assets += 1

                cur.execute(
                    """
                    INSERT INTO upload_sessions (
                        id, media_asset_id, group_id, user_id, object_key,
                        expected_content_type, expected_size_bytes, reserved_bytes,
                        status, attempt_count, expires_at, completed_at, created_at, updated_at
                    ) VALUES (
                        %s, %s, %s, %s, %s,
                        'image/png', %s, 0,
                        'COMPLETED', 1, %s, %s, %s, %s
                    )
                    ON CONFLICT (id) DO NOTHING
                    """,
                    (
                        session_id,
                        media_id,
                        DEMO_GROUP_ID,
                        uploader,
                        orig_key,
                        len(orig_bytes),
                        created_iso,
                        created_iso,
                        created_iso,
                        created_iso,
                    ),
                )

                for variant_name, (t_bytes, t_w, t_h) in thumbs.items():
                    thumb_key = f"groups/{DEMO_GROUP_ID}/thumbnails/{media_id}/demo-{variant_name.lower()}.png"
                    ensure_minio_object(minio_client, bucket, thumb_key, t_bytes, "image/png")
                    cur.execute(
                        """
                        INSERT INTO media_thumbnails (
                            id, media_asset_id, variant, object_key, bucket_name,
                            content_type, width, height, size_bytes, status, created_at, updated_at
                        ) VALUES (%s, %s, %s, %s, %s, 'image/png', %s, %s, %s, 'READY', %s, %s)
                        ON CONFLICT (media_asset_id, variant) DO NOTHING
                        """,
                        (
                            det_uuid(f"thumb-{media_id}-{variant_name}"),
                            media_id,
                            variant_name,
                            thumb_key,
                            bucket,
                            t_w,
                            t_h,
                            len(t_bytes),
                            created_iso,
                            created_iso,
                        ),
                    )

            # Reconcile storage usage strictly for newly seeded assets without overwriting real usage
            cur.execute(
                """
                INSERT INTO storage_usage (id, group_id, quota_limit_bytes, used_bytes, reserved_bytes, asset_count)
                VALUES (%s, %s, 1073741824, %s, 0, %s)
                ON CONFLICT (group_id) DO UPDATE SET
                    used_bytes = storage_usage.used_bytes + %s,
                    asset_count = storage_usage.asset_count + %s,
                    updated_at = CURRENT_TIMESTAMP
                """,
                (
                    det_uuid(f"storage-{DEMO_GROUP_ID}"),
                    DEMO_GROUP_ID,
                    newly_added_bytes,
                    newly_added_assets,
                    newly_added_bytes,
                    newly_added_assets,
                ),
            )

            cur.execute(
                """
                INSERT INTO albums (id, group_id, name, description, cover_media_id, created_by, created_at, updated_at)
                VALUES (%s, %s, %s, %s, %s, %s, '2026-12-25T20:45:00Z', '2026-12-25T20:45:00Z')
                ON CONFLICT (id) DO NOTHING
                """,
                (
                    ALBUM_TRIP_ID,
                    DEMO_GROUP_ID,
                    "[Demo] Weekend Trip Highlights",
                    "Curated receipts and shoreline snapshots from the CircleUp demo trip.",
                    MEDIA_SUNSET_ID,
                    USER_ALICE,
                ),
            )

            for sort_idx, (m_id, actor) in enumerate(
                ((MEDIA_SUNSET_ID, USER_ALICE), (MEDIA_RECEIPT_ID, USER_BOB))
            ):
                cur.execute(
                    """
                    INSERT INTO album_items (id, album_id, media_asset_id, added_by, sort_order, created_at)
                    VALUES (%s, %s, %s, %s, %s, '2026-12-25T20:46:00Z')
                    ON CONFLICT (album_id, media_asset_id) DO NOTHING
                    """,
                    (det_uuid(f"album-item-{m_id}"), ALBUM_TRIP_ID, m_id, actor, sort_idx),
                )

            cur.execute(
                """
                INSERT INTO media_audit_log (id, group_id, actor_user_id, action, target_type, target_id, reason)
                VALUES (%s, %s, %s, 'MEDIA_PROCESSED_READY', 'MEDIA_ASSET', %s, '[Demo] Seeded sample photo')
                ON CONFLICT (id) DO NOTHING
                """,
                (det_uuid("med-aud-1"), DEMO_GROUP_ID, USER_ALICE, MEDIA_SUNSET_ID),
            )
            cur.execute(
                """
                INSERT INTO media_audit_log (id, group_id, actor_user_id, action, target_type, target_id, reason)
                VALUES (%s, %s, %s, 'ALBUM_CREATED', 'ALBUM', %s, '[Demo] Seeded sample album')
                ON CONFLICT (id) DO NOTHING
                """,
                (det_uuid("med-aud-2"), DEMO_GROUP_ID, USER_ALICE, ALBUM_TRIP_ID),
            )
        conn.commit()
    logger.info("media_db + MinIO demo seed ensured (2 READY/CLEAN photos + 6 thumbnails + 1 album)")


def seed_admin_db() -> None:
    with get_db_conn(os.environ.get("ADMIN_DB_NAME", "admin_db")) as conn:
        with conn.cursor() as cur:
            reports = [
                (
                    REPORT_PENDING_ID,
                    USER_ALICE,
                    "COMMENT",
                    "demo-comment-101",
                    USER_OUTSIDER,
                    "SPAM",
                    "[Demo] Unsolicited promotional links pasted in group trip discussion.",
                    json.dumps({"groupId": DEMO_GROUP_ID, "snippet": "promo-link-demo"}),
                    "PENDING",
                    "HIGH",
                    None,
                    None,
                    None,
                    0,
                    "2026-12-25T20:50:00Z",
                    "2026-12-25T20:50:00Z",
                ),
                (
                    REPORT_REVIEW_ID,
                    USER_ALICE,
                    "EXPENSE",
                    EXP_SCOOTER_ID,
                    USER_BOB,
                    "MISUSE_OF_EXPENSE",
                    "[Demo] Requesting moderator check on custom fuel split allocation.",
                    json.dumps({"groupId": DEMO_GROUP_ID, "expenseDescription": "[Demo] Scooter rental & fuel"}),
                    "UNDER_REVIEW",
                    "NORMAL",
                    USER_BOB,
                    None,
                    None,
                    1,
                    "2026-12-25T12:00:00Z",
                    "2026-12-25T12:30:00Z",
                ),
                (
                    REPORT_APPROVED_ID,
                    USER_CAROL,
                    "USER",
                    USER_OUTSIDER,
                    USER_OUTSIDER,
                    "IMPERSONATION",
                    "[Demo] External account impersonated group coordinator during invite test.",
                    json.dumps({"reportedAccount": USER_OUTSIDER}),
                    "APPROVED",
                    "URGENT",
                    USER_BOB,
                    USER_BOB,
                    "2026-12-25T15:10:00Z",
                    2,
                    "2026-12-25T14:00:00Z",
                    "2026-12-25T15:10:00Z",
                ),
            ]
            for row in reports:
                cur.execute(
                    """
                    INSERT INTO reports (
                        id, reporter_user_id, target_type, target_id, target_owner_id,
                        category, reason, evidence_snapshot, status, priority,
                        assigned_admin_id, resolved_by_admin_id, resolved_at, version,
                        created_at, updated_at
                    ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s::jsonb, %s, %s, %s, %s, %s, %s, %s, %s)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    row,
                )

            actions = [
                (
                    det_uuid("adm-act-1"),
                    REPORT_REVIEW_ID,
                    USER_BOB,
                    "START_REVIEW",
                    "PENDING",
                    "UNDER_REVIEW",
                    "[Demo] Claimed expense dispute for review",
                    "Checking custom split totals against scooter receipt.",
                    "NONE",
                    "2026-12-25T12:30:00Z",
                ),
                (
                    det_uuid("adm-act-2"),
                    REPORT_APPROVED_ID,
                    USER_BOB,
                    "START_REVIEW",
                    "PENDING",
                    "UNDER_REVIEW",
                    "[Demo] Escalated impersonation report",
                    "Reviewing invite mismatch reported by Carol.",
                    "NONE",
                    "2026-12-25T14:30:00Z",
                ),
                (
                    det_uuid("adm-act-3"),
                    REPORT_APPROVED_ID,
                    USER_BOB,
                    "APPROVE_REPORT",
                    "UNDER_REVIEW",
                    "APPROVED",
                    "[Demo] Verified impersonation report and issued warning",
                    "Issued formal warning without disrupting demo group assets.",
                    "USER_WARNED",
                    "2026-12-25T15:10:00Z",
                ),
            ]
            for row in actions:
                cur.execute(
                    """
                    INSERT INTO moderation_actions (
                        id, report_id, admin_id, action_type, previous_status,
                        new_status, decision_summary, rationale, enforcement_instruction, created_at
                    ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    row,
                )

            audit_logs = [
                (
                    det_uuid("adm-log-1"),
                    USER_ALICE,
                    "ROLE_USER",
                    "REPORT_SUBMITTED",
                    "REPORT",
                    REPORT_PENDING_ID,
                    None,
                    json.dumps({"status": "PENDING", "priority": "HIGH"}),
                    "2026-12-25T20:50:00Z",
                ),
                (
                    det_uuid("adm-log-2"),
                    USER_BOB,
                    "ROLE_MODERATOR",
                    "REPORT_STATUS_CHANGED",
                    "REPORT",
                    REPORT_REVIEW_ID,
                    json.dumps({"status": "PENDING", "version": 0}),
                    json.dumps({"status": "UNDER_REVIEW", "version": 1}),
                    "2026-12-25T12:30:00Z",
                ),
                (
                    det_uuid("adm-log-3"),
                    USER_BOB,
                    "ROLE_MODERATOR",
                    "MODERATION_DECISION_RECORDED",
                    "REPORT",
                    REPORT_APPROVED_ID,
                    json.dumps({"status": "UNDER_REVIEW", "version": 1}),
                    json.dumps({"status": "APPROVED", "version": 2, "enforcementInstruction": "USER_WARNED"}),
                    "2026-12-25T15:10:00Z",
                ),
            ]
            for row in audit_logs:
                cur.execute(
                    """
                    INSERT INTO admin_audit_logs (
                        id, actor_id, actor_roles, event_type, entity_type,
                        entity_id, before_state, after_state, created_at
                    ) VALUES (%s, %s, %s, %s, %s, %s, %s::jsonb, %s::jsonb, %s)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    row,
                )
        conn.commit()
    logger.info("admin_db demo seed ensured (3 reports across PENDING/UNDER_REVIEW/APPROVED + history + audit)")


def reset_demo_data() -> None:
    minio_client, bucket = get_minio_client()
    demo_keys = [MEDIA_SUNSET_ORIG_KEY, MEDIA_RECEIPT_ORIG_KEY]
    for media_id in DEMO_MEDIA_IDS:
        for variant_name in ("small", "medium", "large"):
            demo_keys.append(f"groups/{DEMO_GROUP_ID}/thumbnails/{media_id}/demo-{variant_name}.png")

    for key in demo_keys:
        try:
            minio_client.remove_object(bucket, key)
        except S3Error:
            pass

    with get_db_conn(os.environ.get("EXPENSE_DB_NAME", "expense_db")) as conn:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM expense_adjustment_shares WHERE adjustment_id = ANY(%s)", (DEMO_ADJUSTMENT_IDS,))
            cur.execute("DELETE FROM expense_adjustments WHERE id = ANY(%s)", (DEMO_ADJUSTMENT_IDS,))
            cur.execute("DELETE FROM expense_shares WHERE expense_id = ANY(%s)", (DEMO_EXPENSE_IDS,))
            cur.execute("DELETE FROM expense_participants WHERE expense_id = ANY(%s)", (DEMO_EXPENSE_IDS,))
            cur.execute("DELETE FROM expenses WHERE id = ANY(%s)", (DEMO_EXPENSE_IDS,))
            cur.execute("DELETE FROM settlements WHERE id = ANY(%s)", (DEMO_SETTLEMENT_IDS,))
            cur.execute(
                "DELETE FROM expense_audit_log WHERE target_id = ANY(%s)",
                (DEMO_EXPENSE_IDS + DEMO_SETTLEMENT_IDS,),
            )
            cur.execute(
                "DELETE FROM outbox_events WHERE aggregate_id = ANY(%s)",
                (DEMO_EXPENSE_IDS + DEMO_SETTLEMENT_IDS,),
            )
        conn.commit()

    with get_db_conn(os.environ.get("MEDIA_DB_NAME", "media_db")) as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT COALESCE(SUM(size_bytes), 0), COUNT(*) FROM media_assets WHERE id = ANY(%s) AND status IN ('READY', 'UPLOADED')", (DEMO_MEDIA_IDS,))
            row = cur.fetchone()
            demo_bytes = int(row[0] or 0) if row else 0
            demo_count = int(row[1] or 0) if row else 0

            cur.execute("DELETE FROM album_items WHERE album_id = ANY(%s) OR media_asset_id = ANY(%s)", (DEMO_ALBUM_IDS, DEMO_MEDIA_IDS))
            cur.execute("DELETE FROM albums WHERE id = ANY(%s)", (DEMO_ALBUM_IDS,))
            cur.execute("DELETE FROM media_thumbnails WHERE media_asset_id = ANY(%s)", (DEMO_MEDIA_IDS,))
            cur.execute("DELETE FROM upload_sessions WHERE media_asset_id = ANY(%s)", (DEMO_MEDIA_IDS,))
            cur.execute("DELETE FROM media_assets WHERE id = ANY(%s)", (DEMO_MEDIA_IDS,))
            cur.execute(
                "DELETE FROM media_audit_log WHERE target_id = ANY(%s)",
                (DEMO_MEDIA_IDS + DEMO_ALBUM_IDS,),
            )
            cur.execute(
                "DELETE FROM outbox_events WHERE aggregate_id = ANY(%s)",
                (DEMO_MEDIA_IDS,),
            )
            cur.execute(
                """
                UPDATE storage_usage
                SET used_bytes = GREATEST(0, used_bytes - %s),
                    asset_count = GREATEST(0, asset_count - %s),
                    updated_at = CURRENT_TIMESTAMP
                WHERE group_id = %s
                """,
                (demo_bytes, demo_count, DEMO_GROUP_ID),
            )
            cur.execute("DELETE FROM storage_usage WHERE group_id = %s AND used_bytes = 0 AND reserved_bytes = 0 AND asset_count = 0", (DEMO_GROUP_ID,))
        conn.commit()

    with get_db_conn(os.environ.get("ADMIN_DB_NAME", "admin_db")) as conn:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM moderation_actions WHERE report_id = ANY(%s)", (DEMO_REPORT_IDS,))
            cur.execute("DELETE FROM reports WHERE id = ANY(%s)", (DEMO_REPORT_IDS,))
            cur.execute("DELETE FROM admin_audit_logs WHERE entity_id = ANY(%s)", (DEMO_REPORT_IDS,))
            cur.execute("DELETE FROM outbox_events WHERE aggregate_id = ANY(%s)", (DEMO_REPORT_IDS,))
        conn.commit()

    logger.info("Reset ONLY deterministic Phase 4 demo records across databases and MinIO.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="CircleUp Phase 4 Demo Data Seeder")
    parser.add_argument(
        "--reset",
        action="store_true",
        help="Remove ONLY deterministic demo records without touching unrelated data or volumes.",
    )
    args = parser.parse_args(argv)

    if args.reset:
        reset_demo_data()
        return 0

    seed_expense_db()
    seed_media_db_and_minio()
    seed_admin_db()
    return 0


if __name__ == "__main__":
    sys.exit(main())
