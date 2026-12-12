"""Snapshot upload to an S3-compatible service."""
from __future__ import annotations

import os
import time
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

VIETNAM_TZ = ZoneInfo("Asia/Ho_Chi_Minh")


class SnapshotStorage:
    # Minio mac dinh cho timeout toi 300s. Upload nam tren duong toi han cua vong
    # lap AI, nen mot S3 chet se dong bang ca vong dem chim. Giu ngan de buoc
    # upload that bai som va vong lap di tiep.
    CONNECT_TIMEOUT_S = 3
    READ_TIMEOUT_S = 5
    # Sau khi that bai, tam nghi upload trong bao lau truoc khi thu lai. Tranh
    # viec moi canh bao phai cho 3s vo ich khi S3 dang chet.
    RETRY_COOLDOWN_S = 30

    def __init__(self, endpoint: str, access_key: str, secret_key: str, bucket: str,
                 secure: bool = False) -> None:
        import urllib3
        from minio import Minio
        self.client = Minio(endpoint.removeprefix("http://").removeprefix("https://"),
                            access_key=access_key, secret_key=secret_key,
                            secure=secure or endpoint.startswith("https://"),
                            http_client=urllib3.PoolManager(
                                timeout=urllib3.Timeout(connect=self.CONNECT_TIMEOUT_S,
                                                        read=self.READ_TIMEOUT_S),
                                retries=urllib3.Retry(total=1, backoff_factor=0.2)))
        self.bucket = bucket
        self._next_retry_at = 0.0

    @classmethod
    def from_environment(cls):
        endpoint = os.getenv("S3_ENDPOINT")
        access_key = os.getenv("S3_ACCESS_KEY")
        secret_key = os.getenv("S3_SECRET_KEY")
        bucket = os.getenv("S3_BUCKET")
        if not all((endpoint, access_key, secret_key, bucket)):
            return None
        return cls(endpoint, access_key, secret_key, bucket,
                   os.getenv("S3_SECURE", "false").lower() == "true")

    def upload(self, image_path: Path, camera_id: str, event_id: str) -> str | None:
        """Day anh len S3 va tra ve key, hoac None neu that bai.

        Chay dong bo thay vi "bao truoc, gui anh sau": cach hai buoc co mot khe ho
        -- neu tin alert-image bi roi (MQTT mat ket noi, tien trinh chet, hai tien
        trinh dung chung client-id) thi key khong bao gio duoc ghi va canh bao
        vinh vien khong co anh, du anh da nam tren S3.

        Tra ve None thay vi nem loi: mat anh con hon mat ca canh bao. Anh van
        duoc giu o dia de gui lai sau.
        """
        if time.monotonic() < self._next_retry_at:
            print("[S3] Dang tam nghi upload sau loi truoc do; giu anh local")
            return None

        day = datetime.now(VIETNAM_TZ).date().isoformat()
        key = f"alerts/{day}/{camera_id}/{event_id}.jpg"
        try:
            if not self.client.bucket_exists(self.bucket):
                self.client.make_bucket(self.bucket)
            self.client.fput_object(self.bucket, key, str(image_path), content_type="image/jpeg")
            return key
        except Exception as exc:
            self._next_retry_at = time.monotonic() + self.RETRY_COOLDOWN_S
            print(f"[S3] Upload {key} that bai ({type(exc).__name__}); giu anh local: {exc}")
            return None

    def close(self) -> None:
        # Minio client khong giu tai nguyen can dong; giu ham de noi goi khong doi.
        pass
