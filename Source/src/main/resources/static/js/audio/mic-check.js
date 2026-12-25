// Thử micro trước khi tập, dùng chung cho trang thiết lập và phòng chờ. Âm thanh chỉ được đo trong trình duyệt, không gửi đi.

import { micErrorMessage, openMicrophone, supportProblem } from './microphone.js';

const VOICE_LEVEL = 0.15;
const QUIET_AFTER_MS = 6000;

/**
 * onChange nhận trạng thái: idle (chưa thử), pending (đang nghe), ok (đã nghe thấy giọng), error (không dùng được).
 */
export function initMicCheck(panel, onChange = () => {}) {
    const status = panel.querySelector('[data-mic-status]');
    const meter = panel.querySelector('[data-mic-meter]');
    const button = panel.querySelector('[data-mic-test]');
    const fallback = panel.querySelector('[data-text-fallback]');
    const idleText = status.textContent;

    let state = 'idle';
    let stream = null;
    let context = null;
    let frameId = null;
    let quietTimer = null;
    let attempt = 0;

    const show = (next, text) => {
        state = next;
        status.textContent = text;
        status.dataset.tone = next;
        fallback.hidden = next !== 'error';
        onChange(next);
    };

    const release = () => {
        attempt++;
        cancelAnimationFrame(frameId);
        clearTimeout(quietTimer);
        stream?.getTracks().forEach(track => { track.onended = null; track.stop(); });
        context?.close().catch(() => {});
        stream = null;
        context = null;
        meter.style.width = '0%';
    };

    /** Trả micro lại cho máy. Kết quả "ok" hoặc "error" được giữ, lần thử dở dang thì bỏ. */
    const stop = () => {
        release();
        button.disabled = false;
        button.textContent = state === 'error' ? 'Thử lại' : state === 'ok' ? 'Thử lại micro' : 'Kiểm tra micro';
        if (state === 'pending') show('idle', idleText);
    };

    const fail = text => {
        release();
        show('error', text);
        button.disabled = false;
        button.textContent = 'Thử lại';
    };

    /** Mở micro; false nếu lỗi, hoặc nếu người dùng đã đổi ý trong lúc trình duyệt hỏi quyền. */
    const open = async () => {
        release();
        const current = attempt;
        button.disabled = true;
        show('pending', 'Hãy cho phép dùng micro nếu trình duyệt hỏi.');

        try {
            const opened = await openMicrophone();

            if (current !== attempt) {
                opened.getTracks().forEach(track => track.stop());
                return false;
            }

            stream = opened;
            button.disabled = false;
            stream.getAudioTracks()[0].onended = () => fail('Micro vừa bị ngắt. Hãy cắm lại hoặc cho phép micro rồi thử lại.');
            return true;
        } catch (error) {
            if (current === attempt) fail(micErrorMessage(error));
            return false;
        }
    };

    const listen = () => {
        const name = stream.getAudioTracks()[0].label;
        const samples = new Float32Array(2048);
        context = new AudioContext();
        const analyser = context.createAnalyser();
        analyser.fftSize = samples.length;
        context.createMediaStreamSource(stream).connect(analyser);

        button.textContent = 'Dừng kiểm tra';
        show('pending', 'Hãy nói thử vài câu...');
        quietTimer = setTimeout(() => {
            status.textContent = `Chưa nghe thấy giọng bạn${name ? ` qua "${name}"` : ''}. `
                + 'Hãy nói to hơn, bật micro trên tai nghe hoặc chọn micro khác trong cài đặt âm thanh của máy.';
        }, QUIET_AFTER_MS);

        const loop = () => {
            analyser.getFloatTimeDomainData(samples);
            const power = samples.reduce((sum, sample) => sum + sample * sample, 0) / samples.length;
            const level = Math.min(1, Math.sqrt(power) * 4);
            meter.style.width = `${Math.round(level * 100)}%`;

            if (state !== 'ok' && level > VOICE_LEVEL) {
                clearTimeout(quietTimer);
                show('ok', `Micro hoạt động tốt${name ? `: ${name}` : ''}.`);
            }

            frameId = requestAnimationFrame(loop);
        };

        loop();
    };

    button.addEventListener('click', async () => {
        if (stream) {
            stop();
        } else if (await open()) {
            listen();
        }
    });

    window.addEventListener('pagehide', stop);

    const problem = supportProblem();

    if (problem) {
        show('error', problem);
        button.hidden = true;
    }

    return {
        stop,
        /** Micro có mở được không. Không bắt người dùng nói, chỉ chắc rằng máy có micro và đã được cho phép. */
        async verify() {
            if (problem) return false;
            const works = stream !== null || state === 'ok' || await open();
            if (works) stop();
            return works;
        },
    };
}
