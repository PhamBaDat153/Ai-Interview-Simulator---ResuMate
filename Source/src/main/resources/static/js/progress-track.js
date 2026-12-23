// Vạch tiến độ theo từng câu hỏi ở phòng phỏng vấn.
const segments = [...document.querySelectorAll('[data-progress-track] i')];

export function renderTrack(current) {
    segments.forEach((segment, index) => {
        segment.classList.toggle('is-done', index + 1 < current);
        segment.classList.toggle('is-current', index + 1 === current);
    });
}
