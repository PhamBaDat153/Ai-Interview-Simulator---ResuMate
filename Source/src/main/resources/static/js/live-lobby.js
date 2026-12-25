// Phòng chờ (chế độ giọng nói): thử micro rồi trả micro lại trước khi vào phòng.

import { initMicCheck } from './audio/mic-check.js';

const mic = initMicCheck(document.querySelector('[data-mic-check]'));
document.querySelector('[data-start-link]').addEventListener('click', mic.stop);
