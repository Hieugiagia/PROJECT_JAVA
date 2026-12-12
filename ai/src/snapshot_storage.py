"""Snapshot upload to an S3-compatible service."""
from __future__ import annotations

import os
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

VIETNAM_TZ = ZoneInfo("Asia/Ho_Chi_Minh")


class SnapshotStorage:
    def __init__(self, endpoint: str, access_key: str, secret_key: str, bucket: str,
                 secure: bool = False) -> None:
        from minio import Minio
        self.client = Minio(endpoint.removeprefix("http://").removeprefix("https://"),
                            access_key=access_key, secret_key=secret_key,
                            secure=secure or endpoint.startswith("https://"))
        self.bucket = bucket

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
        vinh vien khong co anh, du anh da nam tren S3. Voi S3 noi bo, cho ~50ms la
        doi lay su chinh xac.
        """
        day = datetime.now(VIETNAM_TZ).date().isoformat()
        key = f"alerts/{day}/{camera_id}/{event_id}.jpg"
        try:
            if not self.client.bucket_exists(self.bucket):
                self.client.make_bucket(self.bucket)
            self.client.fput_object(self.bucket, key, str(image_path), content_type="image/jpeg")
            return key
        except Exception as exc:
            print(f"[S3] Upload {key} that bai: {exc}")
            return None

    def close(self) -> None:
        # Minio client khong giu tai nguyen can dong; giu ham de noi goi khong doi.
        pass
