"use client";

import { useEffect, useState } from "react";

// ESP32-CAM chi phuc vu DUOC MOT client stream tai mot thoi diem: stream_handler
// ben firmware co vong `while(true)` khong bao gio tra ve, nen task httpd bi
// chiem vinh vien va client thu hai bi treo du TCP da bat tay.
//
// Vi vay Edge AI la client DUY NHAT cua :81, trinh duyet chi doc :8090 (stream
// da ve vach dem). Neu trinh duyet cung mo :81 thi no tranh socket voi AI, ca
// hai cung timeout -> component cu doi nguon lien tuc -> camera nhay nhay.
//
// Khi chua co best.pt, start_system.py van mo relay MJPEG tho tai :8090 nen
// :8090 luon la endpoint duy nhat can dung.
function streamUrls(): string[] {
  const configured = process.env.NEXT_PUBLIC_AI_STREAM_URL;
  const host =
    typeof window === "undefined" ? "localhost" : window.location.hostname;
  const protocol =
    typeof window === "undefined" ? "http:" : window.location.protocol;
  return [configured || `${protocol}//${host}:8090/stream`];
}

export default function CameraStream({
  fitVideo = false,
}: {
  fitVideo?: boolean;
}) {
  const [inputUrl, setInputUrl] = useState("");
  const [activeUrl, setActiveUrl] = useState("");
  const [manualStop, setManualStop] = useState(false);
  const [retryCount, setRetryCount] = useState(0);
  const [reconnecting, setReconnecting] = useState(false);
  const [error, setError] = useState("");
  // Which candidate is on screen.
  const [sourceIndex, setSourceIndex] = useState(0);
  // Tang dan khi lien tuc that bai: 2s, 4s, 8s ... 16s. Truoc day retry co dinh
  // 2.5s nen khi Edge AI chua kip khoi dong, the camera cu thay anh -> loi ->
  // thay anh, tao cam giac "nhay nhay" ma khong bao gio len hinh.
  const [backoffMs, setBackoffMs] = useState(2000);
  const MAX_BACKOFF_MS = 16000;

  useEffect(() => {
    const target = streamUrls()[0];
    setInputUrl(target);
    setActiveUrl(target);
  }, []);

  useEffect(() => {
    if (!reconnecting || manualStop) return;
    const timer = setTimeout(() => {
      const target = (inputUrl.trim() || streamUrls()[0]);
      setActiveUrl(target);
      setRetryCount((n) => n + 1);
      setReconnecting(false);
    }, backoffMs);
    return () => clearTimeout(timer);
  }, [reconnecting, manualStop, inputUrl, backoffMs]);

  function toggleStream() {
    if (activeUrl || reconnecting) {
      setManualStop(true);
      setReconnecting(false);
      setActiveUrl("");
      setError("");
      return;
    }

    try {
      const url = new URL(inputUrl.trim());

      if (!["http:", "https:"].includes(url.protocol)) {
        throw new Error();
      }

      setManualStop(false);
      setReconnecting(false);
      setError("");
      setBackoffMs(2000);
      setRetryCount((n) => n + 1);
      setActiveUrl(url.toString());
    } catch {
      setError("Địa chỉ video không hợp lệ.");
    }
  }

  return (
    <section className="camera-panel">
      <h3>Camera AI trực tiếp</h3>

      <p className="description">
        Video tự động kết nối từ ESP32-CAM / Edge AI khi mở hệ thống.
      </p>

      <div
        className={`video-frame${fitVideo ? " fit-video" : ""}${
          activeUrl ? " playing" : ""
        }`}
      >
        {activeUrl ? (
          <img
            key={`${activeUrl}#${retryCount}`}
            src={activeUrl}
            alt="Camera nhận diện chim yến"
            onLoad={() => {
              setError("");
              setReconnecting(false);
              setBackoffMs(2000);
            }}
            onError={() => {
              if (manualStop) {
                setActiveUrl("");
                setError(
                  "Không mở được video. Kiểm tra ESP32-CAM / start.bat rồi thử lại."
                );
                return;
              }
              // Try the next source before giving up. Thuong chi co dung mot
              // nguon (:8090) vi ESP32-CAM chi chiu duoc 1 client stream.
              const candidates = streamUrls();
              const next = sourceIndex + 1;
              if (next < candidates.length) {
                setSourceIndex(next);
                setActiveUrl(candidates[next]);
                setRetryCount((n) => n + 1);
                setError("");
                return;
              }
              setSourceIndex(0);
              setActiveUrl("");
              setReconnecting(true);
              setBackoffMs((ms) => Math.min(ms * 2, MAX_BACKOFF_MS));
              setError("Đang chờ tín hiệu camera, sẽ tự động kết nối lại...");
            }}
          />
        ) : (
          <div className="placeholder">
            <span aria-hidden="true">◉</span>
            <strong>{reconnecting ? "Đang kết nối camera..." : "Camera đang tắt"}</strong>
            <p>
              {reconnecting
                ? "Hệ thống đang tự kết nối lại luồng video."
                : "Bấm “Mở video AI” để bắt đầu xem."}
            </p>
          </div>
        )}
      </div>

      <div className="connection">
        <input
          aria-label="Địa chỉ video AI"
          value={inputUrl}
          disabled={Boolean(activeUrl)}
          onChange={(event) => setInputUrl(event.target.value)}
          placeholder="http://<camera-ip>:81/stream"
        />

        <button
          type="button"
          className={activeUrl || reconnecting ? "stop" : ""}
          onClick={toggleStream}
        >
          {activeUrl || reconnecting ? "Dừng xem" : "Mở video AI"}
        </button>
      </div>

      {activeUrl && (
        <p className="stream-note">Đang phát luồng video camera trực tiếp.</p>
      )}

      {error && (
        <p className="error" role="alert">
          {error}
        </p>
      )}

      <style jsx>{`
        .camera-panel {
          background: #fff;
          padding: 22px;
          border: 1px solid #e2e8f0;
          border-radius: 14px;
          min-width: 0;
        }

        h3 {
          margin: 0;
          color: #1e293b;
          font-size: 18px;
          font-weight: 600;
        }

        .description {
          margin: 8px 0 18px;
          color: #64748b;
          font-size: 13px;
          line-height: 1.6;
        }

        /* Monitoring */
        .video-frame {
          width: 100%;
          height: 400px;
          background: #0f172a;
          border: 1px solid #e2e8f0;
          border-radius: 12px;
          overflow: hidden;
        }

        .video-frame img {
          display: block;
          width: 100%;
          height: 100%;
          object-fit: contain;
        }

        /* Dashboard: khung ôm vừa ảnh */
        .video-frame.fit-video {
          width: fit-content;
          max-width: 100%;
          height: auto;
          margin: 0 auto;
        }

        .video-frame.fit-video img {
          width: auto;
          height: auto;
          max-width: 100%;
          max-height: 400px;
        }

        .video-frame.fit-video:not(.playing) {
          width: 100%;
          max-width: 600px;
          height: 400px;
        }

        .placeholder {
          box-sizing: border-box;
          height: 100%;
          display: flex;
          flex-direction: column;
          justify-content: center;
          align-items: center;
          padding: 20px;
          text-align: center;
          color: #94a3b8;
          gap: 10px;
        }

        .placeholder > span {
          font-size: 36px;
          color: #818cf8;
        }

        .placeholder strong {
          font-size: 14px;
          color: #e2e8f0;
        }

        .placeholder p {
          font-size: 12px;
          margin: 0;
        }

        .connection {
          display: flex;
          gap: 10px;
          margin-top: 18px;
        }

        input {
          box-sizing: border-box;
          flex: 1;
          min-width: 0;
          padding: 11px 12px;
          border: 1px solid #dbe3ef;
          border-radius: 8px;
          font-size: 12px;
          color: #475569;
          background: #f8fafc;
        }

        button {
          padding: 11px 18px;
          border: 1px solid #4f46e5;
          border-radius: 8px;
          background: #4f46e5;
          color: #fff;
          font-family: inherit;
          font-size: 12px;
          font-weight: 600;
          cursor: pointer;
          white-space: nowrap;
        }

        button:hover {
          background: #4338ca;
        }

        button.stop {
          background: #dc2626;
          border-color: #dc2626;
          color: #fff;
        }

        button.stop:hover {
          background: #b91c1c;
        }

        .stream-note {
          font-size: 12px;
          color: #64748b;
          margin: 10px 0 0;
        }

        .error {
          color: #b91c1c;
          font-size: 12px;
          line-height: 1.6;
          margin: 12px 0 0;
        }

        input:focus-visible,
        button:focus-visible {
          outline: 3px solid #c7d2fe;
          outline-offset: 2px;
        }

        @media (max-width: 480px) {
          .camera-panel {
            padding: 16px;
          }

          .connection {
            flex-wrap: wrap;
          }

          .connection input {
            flex-basis: 100%;
          }

          .connection button {
            width: 100%;
          }
        }
      `}</style>
    </section>
  );
}