/**
 * HLS playback through hls.js with the stream token in an `Authorization: Bearer` header (the only way MediaMTX accepts
 * a browser credential for HLS; the browser's built-in HLS player cannot add headers, so it is not used). The token is
 * never put in a URL, logged or stored, and no cookies are added by this code.
 */

export class HlsError extends Error {
  constructor(message: string) {
    super(message); // generic text only: no URL, no token
    this.name = 'HlsError';
  }
}

export interface HlsHandle {
  stop(): void;
}

export async function playHls(video: HTMLVideoElement, url: string, token: string, onFatal: () => void): Promise<HlsHandle> {
  const { default: Hls } = await import('hls.js');
  if (!Hls.isSupported()) throw new HlsError('This browser cannot play the video');
  const hls = new Hls({
    lowLatencyMode: true,
    xhrSetup: (xhr) => {
      xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    },
  });
  let stopped = false;
  hls.on(Hls.Events.ERROR, (_evt, data) => {
    if (data.fatal && !stopped) {
      stopped = true;
      hls.destroy();
      onFatal();
    }
  });
  hls.loadSource(url);
  hls.attachMedia(video);
  void video.play().catch(() => undefined);
  return {
    stop: () => {
      if (stopped) return;
      stopped = true;
      hls.destroy();
    },
  };
}
