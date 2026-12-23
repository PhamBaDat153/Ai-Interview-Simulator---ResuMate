// Phòng chờ (chế độ giọng nói): kiểm tra hỗ trợ trình duyệt, xin quyền micro và hiển thị mức âm lượng.

import { micErrorMessage, openMicrophone, supportProblem } from './audio/microphone.js';

const panel = document.querySelector('[data-mic-check]');

if (panel) {
    const status = panel.querySelector('[data-mic-status]');
    const meter = panel.querySelector('[data-mic-meter]');
    const testButton = panel.querySelector('[data-mic-test]');
    const fallback = panel.querySelector('[data-text-fallback]');
    const startLink = document.querySelector('[data-start-link]');

    let stream = null;
    let context = null;
    let frameId = null;
    let heardVoice = false;

    const setStatus = (text, tone) => {
        status.textContent = text;
        status.dataset.tone = tone;
    };

    const stop = () => {
        cancelAnimationFrame(frameId);
        stream?.getTracks().forEach(track => track.stop());
        context?.close().catch(() => {});
        stream = null;
        context = null;
        meter.style.width = '0%';
    };

    const showFallback = message => {
        setStatus(message, 'error');
        testButton.hidden = true;
        fallback.hidden = false;
    };

    const measure = analyser => {
        const samples = new Float32Array(analyser.fftSize);

        const loop = () => {
            analyser.getFloatTimeDomainData(samples);
            let sum = 0;
            for (const sample of samples) sum += sample * sample;
            const level = Math.min(1, Math.sqrt(sum / samples.length) * 4);

            meter.style.width = `${Math.round(level * 100)}%`;

            if (!heardVoice && level > 0.15) {
                heardVoice = true;
                setStatus('Micro hoạt động tốt. Bạn đã sẵn sàng!', 'ok');
            }

            frameId = requestAnimationFrame(loop);
        };

        loop();
    };

    testButton.addEventListener('click', async () => {
        if (stream) {
            stop();
            testButton.textContent = 'Kiểm tra micro';
            return;
        }

        testButton.disabled = true;

        try {
            stream = await openMicrophone();
        } catch (error) {
            setStatus(micErrorMessage(error), 'error');
            testButton.textContent = 'Thử lại';
            fallback.hidden = false;
            return;
        } finally {
            testButton.disabled = false;
        }

        fallback.hidden = true;
        context = new AudioContext();
        const analyser = context.createAnalyser();
        analyser.fftSize = 2048;
        context.createMediaStreamSource(stream).connect(analyser);

        heardVoice = false;
        testButton.textContent = 'Dừng kiểm tra';
        setStatus('Hãy nói thử vài câu...', 'pending');
        measure(analyser);
    });

    // Giải phóng micro trước khi vào phòng phỏng vấn.
    startLink?.addEventListener('click', stop);
    window.addEventListener('pagehide', stop);

    const problem = supportProblem();
    if (problem) {
        showFallback(problem);
    }
}
