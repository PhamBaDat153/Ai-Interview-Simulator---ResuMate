// Mở micro và giải thích lỗi, dùng chung cho trang thiết lập và phòng phỏng vấn.

const PROCESSING = { echoCancellation: true, noiseSuppression: true, autoGainControl: true };

// Đầu vào thu lại âm thanh của máy chứ không phải giọng người dùng.
const LOOPBACK_LABEL = /stereo mix|what u hear|loopback|monitor of/i;

const isBlocked = error => error?.name === 'NotAllowedError' || error?.name === 'SecurityError';

/** Trả về lý do trình duyệt không dùng được micro, hoặc null nếu dùng được. */
export function supportProblem() {
    if (!window.isSecureContext) {
        return 'Trình duyệt chỉ cho phép dùng micro trên kết nối an toàn (HTTPS hoặc localhost).';
    }

    if (!navigator.mediaDevices?.getUserMedia) {
        return 'Trình duyệt của bạn không hỗ trợ ghi âm từ micro. Hãy dùng Chrome hoặc Edge mới nhất.';
    }

    if (!window.AudioContext || !window.AudioWorkletNode) {
        return 'Trình duyệt của bạn không hỗ trợ xử lý âm thanh. Hãy dùng Chrome hoặc Edge mới nhất.';
    }

    return null;
}

/**
 * Mở micro mặc định. Nếu không mở được (thiết bị bận, đã rút, không nhận cấu hình)
 * thì thử lại với cấu hình tối thiểu, rồi lần lượt từng micro khác trên máy.
 */
export async function openMicrophone() {
    const media = navigator.mediaDevices;
    let firstError;

    for (const audio of [PROCESSING, true]) {
        try {
            return await media.getUserMedia({ audio });
        } catch (error) {
            if (isBlocked(error)) throw error;
            firstError ??= error;
        }
    }

    const devices = await media.enumerateDevices().catch(() => []);
    const others = devices.filter(device => device.kind === 'audioinput'
        && device.label && !LOOPBACK_LABEL.test(device.label)
        && device.deviceId !== 'default' && device.deviceId !== 'communications');

    for (const device of others) {
        try {
            return await media.getUserMedia({ audio: { ...PROCESSING, deviceId: { exact: device.deviceId } } });
        } catch {
            // Thử micro tiếp theo.
        }
    }

    throw firstError;
}

export function micErrorMessage(error) {
    console.error('Không mở được micro:', error);

    switch (error?.name) {
        case 'NotAllowedError':
        case 'SecurityError':
            return 'Trình duyệt đang chặn micro. Hãy bấm biểu tượng bên trái thanh địa chỉ, cho phép micro rồi thử lại. '
                + 'Nếu bạn mở trang trong khung xem trước của ứng dụng khác, hãy mở bằng Chrome hoặc Edge.';
        case 'NotFoundError':
            return 'Không tìm thấy micro. Hãy kết nối micro rồi thử lại.';
        case 'NotReadableError':
        case 'AbortError':
            return 'Không mở được micro. Hãy đóng ứng dụng đang dùng micro (Discord, Zalo, Zoom) '
                + 'hoặc chọn micro khác trong cài đặt âm thanh của máy, rồi thử lại.';
        default:
            return `Không mở được micro (${error?.name || 'lỗi không rõ'}). Hãy tải lại trang, hoặc thử bằng Chrome hay Edge mới nhất.`;
    }
}
