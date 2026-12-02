/**
 * Development test source: a colour-bar pattern rendered in the browser and played through a real
 * <video> element (canvas.captureStream). It is always labelled "TEST VIDEO — NOT A CCTV CAMERA"
 * and the player never shows the LIVE indicator for it.
 */
export function startTestPattern(video: HTMLVideoElement): () => void {
  const canvas = document.createElement('canvas');
  canvas.width = 1280;
  canvas.height = 720;
  const ctx = canvas.getContext('2d');
  if (!ctx || typeof canvas.captureStream !== 'function') {
    throw new Error('Test pattern not supported in this browser');
  }

  const bars = ['#c0c0c0', '#c0c000', '#00c0c0', '#00c000', '#c000c0', '#c00000', '#0000c0'];
  let frame = 0;

  const draw = () => {
    const w = canvas.width;
    const h = canvas.height;
    const barH = h * 0.62;
    const bw = w / bars.length;
    bars.forEach((c, i) => {
      ctx.fillStyle = c;
      ctx.fillRect(i * bw, 0, bw + 1, barH);
    });
    // moving sweep line so motion is visible
    const x = (frame * 6) % w;
    ctx.fillStyle = 'rgba(255,255,255,.85)';
    ctx.fillRect(x, 0, 6, barH);

    ctx.fillStyle = '#0b2d5b';
    ctx.fillRect(0, barH, w, h - barH);
    ctx.fillStyle = '#6aa336';
    ctx.fillRect(0, barH, w, 8);

    ctx.fillStyle = '#ffffff';
    ctx.font = '900 46px Lato, Arial, sans-serif';
    ctx.textBaseline = 'middle';
    ctx.fillText('TEST VIDEO — NOT A CCTV CAMERA', 48, barH + 78);
    ctx.font = '400 26px Lato, Arial, sans-serif';
    ctx.fillStyle = '#cfd8e6';
    ctx.fillText('Opalzora Live View · development test source', 48, barH + 136);
    ctx.font = '700 30px Lato, Arial, sans-serif';
    ctx.fillStyle = '#ffffff';
    const t = new Date().toLocaleTimeString('en-IN', { hour12: false });
    ctx.fillText(t, w - 48 - ctx.measureText(t).width, barH + 78);
    ctx.font = '400 20px Lato, Arial, sans-serif';
    ctx.fillStyle = '#cfd8e6';
    const f = `frame ${frame}`;
    ctx.fillText(f, w - 48 - ctx.measureText(f).width, barH + 136);
    frame++;
  };

  draw();
  const timer = window.setInterval(draw, 40);
  const stream = canvas.captureStream(25);
  video.srcObject = stream;

  return () => {
    window.clearInterval(timer);
    stream.getTracks().forEach((t) => t.stop());
    if (video.srcObject === stream) video.srcObject = null;
  };
}
