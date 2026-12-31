/* Minimal pure-JS QR Code Model 2 (Byte mode, ECC Level L, Versions 1..10) -> SVG. Zero network calls. */
(function () {
  "use strict";
  // [totalCodewords, ecPerBlock, numBlocksGroup1, dataPerBlock1, numBlocksGroup2, dataPerBlock2, alignmentCenters]
  const VERSIONS = [
    null,
    [26, 7, 1, 19, 0, 0, []],
    [44, 10, 1, 34, 0, 0, [6, 18]],
    [70, 15, 1, 55, 0, 0, [6, 22]],
    [100, 20, 1, 80, 0, 0, [6, 26]],
    [134, 26, 1, 108, 0, 0, [6, 30]],
    [172, 18, 2, 68, 0, 0, [6, 34]],
    [196, 20, 2, 78, 0, 0, [6, 22, 38]],
    [242, 24, 2, 97, 0, 0, [6, 24, 42]],
    [292, 30, 2, 116, 0, 0, [6, 26, 46]],
    [346, 18, 2, 68, 2, 69, [6, 28, 50]],
  ];
  const MAX_BYTES = [0, 17, 32, 53, 78, 106, 134, 154, 192, 230, 271];

  const EXP = new Uint8Array(512);
  const LOG = new Uint8Array(256);
  let x = 1;
  for (let i = 0; i < 255; i++) {
    EXP[i] = x;
    EXP[i + 255] = x;
    LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  function gfMul(a, b) {
    return a === 0 || b === 0 ? 0 : EXP[LOG[a] + LOG[b]];
  }
  function rsGenerator(degree) {
    let poly = [1];
    for (let i = 0; i < degree; i++) {
      const next = new Array(poly.length + 1).fill(0);
      for (let j = 0; j < poly.length; j++) {
        next[j] ^= poly[j];
        next[j + 1] ^= gfMul(poly[j], EXP[i]);
      }
      poly = next;
    }
    return poly;
  }
  function rsRemainder(data, ecLen) {
    const gen = rsGenerator(ecLen);
    const res = new Uint8Array(ecLen);
    for (let i = 0; i < data.length; i++) {
      const factor = data[i] ^ res[0];
      res.copyWithin(0, 1);
      res[ecLen - 1] = 0;
      for (let j = 0; j < ecLen; j++) {
        res[j] ^= gfMul(gen[j + 1], factor);
      }
    }
    return res;
  }
  function encodeBits(bytes, ver) {
    const spec = VERSIONS[ver];
    const dataTotal = spec[2] * spec[3] + spec[4] * spec[5];
    const bits = [];
    const push = (val, len) => {
      for (let i = len - 1; i >= 0; i--) bits.push((val >>> i) & 1);
    };
    push(0b0100, 4); // byte mode
    push(bytes.length, ver <= 9 ? 8 : 16);
    for (let i = 0; i < bytes.length; i++) push(bytes[i], 8);
    const term = Math.min(4, dataTotal * 8 - bits.length);
    push(0, term);
    while (bits.length % 8 !== 0) bits.push(0);
    const codewords = [];
    for (let i = 0; i < bits.length; i += 8) {
      let b = 0;
      for (let j = 0; j < 8; j++) b = (b << 1) | bits[i + j];
      codewords.push(b);
    }
    const pads = [0xec, 0x11];
    let p = 0;
    while (codewords.length < dataTotal) codewords.push(pads[p++ & 1]);

    const blocks = [];
    let off = 0;
    for (let i = 0; i < spec[2]; i++) {
      const d = codewords.slice(off, off + spec[3]);
      off += spec[3];
      blocks.push({ d, e: rsRemainder(d, spec[1]) });
    }
    for (let i = 0; i < spec[4]; i++) {
      const d = codewords.slice(off, off + spec[5]);
      off += spec[5];
      blocks.push({ d, e: rsRemainder(d, spec[1]) });
    }
    const out = [];
    const maxData = Math.max(spec[3], spec[5]);
    for (let i = 0; i < maxData; i++) {
      blocks.forEach((bl) => { if (i < bl.d.length) out.push(bl.d[i]); });
    }
    for (let i = 0; i < spec[1]; i++) {
      blocks.forEach((bl) => { out.push(bl.e[i]); });
    }
    return out;
  }
  function bchFormat(data) {
    let d = data << 10;
    while (Math.floor(Math.log2(d || 1)) >= 10) {
      d ^= 0x537 << (Math.floor(Math.log2(d)) - 10);
    }
    return ((data << 10) | d) ^ 0x5412;
  }
  function bchVersion(ver) {
    let d = ver << 12;
    while (Math.floor(Math.log2(d || 1)) >= 12) {
      d ^= 0x1f25 << (Math.floor(Math.log2(d)) - 12);
    }
    return (ver << 12) | d;
  }
  function buildMatrix(text) {
    const bytes = new TextEncoder().encode(text);
    let ver = 1;
    while (ver <= 10 && bytes.length > MAX_BYTES[ver]) ver++;
    if (ver > 10) throw new Error("QR payload too long");
    const size = 17 + ver * 4;
    const base = Array.from({ length: size }, () => new Int8Array(size));
    const isFunc = Array.from({ length: size }, () => new Uint8Array(size));
    const setFunc = (r, c, v) => {
      if (r >= 0 && r < size && c >= 0 && c < size) {
        base[r][c] = v ? 1 : 0;
        isFunc[r][c] = 1;
      }
    };
    const drawFinder = (tr, tc) => {
      for (let dr = -1; dr <= 7; dr++) {
        for (let dc = -1; dc <= 7; dc++) {
          const inB = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
          const dark = inB && (
            dr === 0 || dr === 6 || dc === 0 || dc === 6 ||
            (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4)
          );
          setFunc(tr + dr, tc + dc, dark ? 1 : 0);
        }
      }
    };
    drawFinder(0, 0);
    drawFinder(0, size - 7);
    drawFinder(size - 7, 0);

    for (let i = 8; i < size - 8; i++) {
      setFunc(6, i, i % 2 === 0 ? 1 : 0);
      setFunc(i, 6, i % 2 === 0 ? 1 : 0);
    }
    const aligns = VERSIONS[ver][6];
    for (let i = 0; i < aligns.length; i++) {
      for (let j = 0; j < aligns.length; j++) {
        if ((i === 0 && j === 0) || (i === 0 && j === aligns.length - 1) || (i === aligns.length - 1 && j === 0)) continue;
        const cr = aligns[i];
        const cc = aligns[j];
        for (let dr = -2; dr <= 2; dr++) {
          for (let dc = -2; dc <= 2; dc++) {
            setFunc(cr + dr, cc + dc, Math.max(Math.abs(dr), Math.abs(dc)) !== 1 ? 1 : 0);
          }
        }
      }
    }
    // Reserve format info cells
    for (let i = 0; i <= 8; i++) {
      if (!isFunc[8][i]) setFunc(8, i, 0);
      if (!isFunc[i][8]) setFunc(i, 8, 0);
    }
    for (let i = 0; i < 8; i++) {
      setFunc(8, size - 1 - i, 0);
      if (i < 7) setFunc(size - 1 - i, 8, 0);
    }
    setFunc(size - 8, 8, 1); // dark module
    if (ver >= 7) {
      const vb = bchVersion(ver);
      for (let i = 0; i < 18; i++) {
        const bit = (vb >>> i) & 1;
        const a = size - 11 + (i % 3);
        const b = Math.floor(i / 3);
        setFunc(a, b, bit);
        setFunc(b, a, bit);
      }
    }
    const cw = encodeBits(bytes, ver);
    let bitIdx = 0;
    let up = true;
    for (let right = size - 1; right >= 1; right -= 2) {
      if (right === 6) right = 5;
      for (let vert = 0; vert < size; vert++) {
        const r = up ? size - 1 - vert : vert;
        for (let j = 0; j < 2; j++) {
          const c = right - j;
          if (isFunc[r][c]) continue;
          const bytePos = bitIdx >>> 3;
          const bit = bytePos < cw.length ? (cw[bytePos] >>> (7 - (bitIdx & 7))) & 1 : 0;
          base[r][c] = bit;
          bitIdx++;
        }
      }
      up = !up;
    }
    function applyMask(m) {
      const g = base.map((row) => new Int8Array(row));
      for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
          if (isFunc[r][c]) continue;
          let inv = false;
          if (m === 0) inv = (r + c) % 2 === 0;
          else if (m === 1) inv = r % 2 === 0;
          else if (m === 2) inv = c % 3 === 0;
          else if (m === 3) inv = (r + c) % 3 === 0;
          else if (m === 4) inv = (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0;
          else if (m === 5) inv = ((r * c) % 2 + (r * c) % 3) === 0;
          else if (m === 6) inv = (((r * c) % 2 + (r * c) % 3) % 2) === 0;
          else inv = (((r + c) % 2 + (r * c) % 3) % 2) === 0;
          if (inv) g[r][c] ^= 1;
        }
      }
      const fmt = bchFormat((0b01 << 3) | m); // ECC L = 01
      for (let i = 0; i <= 5; i++) g[8][i] = (fmt >>> (14 - i)) & 1;
      g[8][7] = (fmt >>> 8) & 1;
      g[8][8] = (fmt >>> 7) & 1;
      g[7][8] = (fmt >>> 6) & 1;
      for (let i = 9; i < 15; i++) g[14 - i][8] = (fmt >>> (14 - i)) & 1;
      for (let i = 0; i < 8; i++) g[8][size - 1 - i] = (fmt >>> i) & 1;
      for (let i = 0; i < 7; i++) g[size - 1 - i][8] = (fmt >>> (14 - i)) & 1;
      return g;
    }
    function penalty(g) {
      let score = 0;
      for (let r = 0; r < size; r++) {
        let run = 1;
        for (let c = 1; c < size; c++) {
          if (g[r][c] === g[r][c - 1]) { run++; if (run === 5) score += 3; else if (run > 5) score += 1; }
          else run = 1;
        }
      }
      for (let c = 0; c < size; c++) {
        let run = 1;
        for (let r = 1; r < size; r++) {
          if (g[r][c] === g[r - 1][c]) { run++; if (run === 5) score += 3; else if (run > 5) score += 1; }
          else run = 1;
        }
      }
      for (let r = 0; r < size - 1; r++) {
        for (let c = 0; c < size - 1; c++) {
          const s = g[r][c] + g[r][c + 1] + g[r + 1][c] + g[r + 1][c + 1];
          if (s === 0 || s === 4) score += 3;
        }
      }
      return score;
    }
    let best = applyMask(0);
    let bestScore = penalty(best);
    for (let m = 1; m < 8; m++) {
      const cand = applyMask(m);
      const sc = penalty(cand);
      if (sc < bestScore) { bestScore = sc; best = cand; }
    }
    return best;
  }

  window.TripventoryQR = {
    toSvgElement(text, pxSize) {
      const grid = buildMatrix(String(text));
      const size = grid.length;
      const quiet = 4;
      const total = size + quiet * 2;
      const svgNS = "http://www.w3.org/2000/svg";
      const svg = document.createElementNS(svgNS, "svg");
      svg.setAttribute("xmlns", svgNS);
      svg.setAttribute("viewBox", `0 0 ${total} ${total}`);
      svg.setAttribute("width", String(pxSize || 196));
      svg.setAttribute("height", String(pxSize || 196));
      svg.setAttribute("role", "img");
      svg.setAttribute("aria-label", "QR");
      const bg = document.createElementNS(svgNS, "rect");
      bg.setAttribute("width", String(total));
      bg.setAttribute("height", String(total));
      bg.setAttribute("fill", "#FFFFFF");
      svg.appendChild(bg);
      let d = "";
      for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
          if (grid[r][c]) d += `M${c + quiet},${r + quiet}h1v1h-1z`;
        }
      }
      const path = document.createElementNS(svgNS, "path");
      path.setAttribute("d", d);
      path.setAttribute("fill", "#08111F");
      svg.appendChild(path);
      return svg;
    },
  };
})();
