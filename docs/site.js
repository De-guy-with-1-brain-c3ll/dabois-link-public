(() => {
  const canvas = document.querySelector('.triangle-grid');
  const context = canvas.getContext('2d');
  if (!context) return;

  const motion = matchMedia('(prefers-reduced-motion: reduce)');
  const cards = document.querySelectorAll('.panel, .quick > a, .screenshot');
  const colors = ['166, 244, 139', '85, 226, 218', '164, 143, 251', '244, 146, 205'];
  const side = 76;
  const rowHeight = side * Math.sqrt(3) / 2;
  const pointer = { x: Infinity, y: Infinity };
  let triangles = [];
  let frame = 0;
  let width;
  let height;

  const clamp = (value) => Math.max(0, Math.min(1, value));

  function render() {
    frame = 0;
    context.clearRect(0, 0, width, height);
    for (const { points, x, y, color, tone } of triangles) {
      const proximity = clamp(1 - Math.hypot(x - pointer.x, y - pointer.y) / 245);
      const glow = proximity * proximity;
      context.beginPath();
      points.forEach(([px, py], index) => {
        if (index === 0) context.moveTo(px, py);
        else context.lineTo(px, py);
      });
      context.closePath();
      context.fillStyle = 'rgba(' + color + ',' + (tone + glow * 0.26) + ')';
      context.strokeStyle = 'rgba(' + color + ',' + (0.10 + glow * 0.42) + ')';
      context.fill();
      context.stroke();
    }

    for (const card of cards) {
      if (motion.matches) {
        card.style.removeProperty('--entry-scale');
        continue;
      }
      const { top } = card.getBoundingClientRect();
      const progress = clamp((height - top) / Math.min(height * 0.38, 290));
      card.style.setProperty('--entry-scale', 0.94 + progress * 0.06);
    }
  }

  function schedule() {
    if (!frame) frame = requestAnimationFrame(render);
  }

  function resize() {
    width = window.innerWidth;
    height = window.innerHeight;
    const pixelRatio = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = Math.round(width * pixelRatio);
    canvas.height = Math.round(height * pixelRatio);
    context.setTransform(pixelRatio, 0, 0, pixelRatio, 0, 0);
    context.lineWidth = 0.7;
    triangles = [];

    function add(points, row, column, orientation) {
      const [a, b, c] = points;
      const seed = (row * 47 + (column + 2) * 31 + orientation * 17) % 97;
      triangles.push({
        points,
        x: (a[0] + b[0] + c[0]) / 3,
        y: (a[1] + b[1] + c[1]) / 3,
        color: colors[seed % colors.length],
        tone: seed % 7 === 0 ? 0.095 : 0.022,
      });
    }

    for (let row = 0; row * rowHeight < height; row++) {
      const y = row * rowHeight;
      const offset = (row % 2) * side / 2;
      const shift = side / 2 - 2 * offset;
      for (let column = -1; column * side < width + side; column++) {
        const x = column * side + offset;
        const upper = [x, y];
        const upperRight = [x + side, y];
        const lower = [x + shift, y + rowHeight];
        const lowerRight = [x + shift + side, y + rowHeight];
        if (shift > 0) {
          add([upper, upperRight, lower], row, column, 0);
          add([upperRight, lower, lowerRight], row, column, 1);
        } else {
          add([upper, upperRight, lowerRight], row, column, 0);
          add([upper, lower, lowerRight], row, column, 1);
        }
      }
    }
    schedule();
  }

  function clearPointer() {
    pointer.x = Infinity;
    pointer.y = Infinity;
    schedule();
  }

  window.addEventListener('pointermove', (event) => {
    if (motion.matches || event.pointerType === 'touch') return;
    pointer.x = event.clientX;
    pointer.y = event.clientY;
    schedule();
  }, { passive: true });
  document.documentElement.addEventListener('pointerleave', clearPointer);
  window.addEventListener('blur', clearPointer);
  window.addEventListener('scroll', () => {
    if (!motion.matches) schedule();
  }, { passive: true });
  window.addEventListener('resize', resize);
  motion.addEventListener('change', clearPointer);
  resize();
})();
