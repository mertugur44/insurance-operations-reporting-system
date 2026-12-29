export function escape(value) {
    return String(value ?? '').replace(/[&<>"']/g, character => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    })[character]);
}

export let session;
let csrfToken;

export async function loadSession() {
    session = await data('/api/session');
    csrfToken = await data('/csrf');
    return csrfToken;
}

export async function request(path, body, options = {}) {
    let response;
    try {
        response = await fetch(path, body === undefined ? options : {
            ...options, method: 'POST', headers: {'Content-Type': 'application/json',
                [csrfToken.headerName]: csrfToken.token}, body: JSON.stringify(body)
        });
    } catch (error) {
        if (error.name === 'AbortError') throw error;
        throw new Error('Sunucuya bağlanılamadı. Uygulamanın çalıştığından emin olun.');
    }
    if (!response.ok) {
        if (response.status === 401) location.replace('/login.html');
        const problem = await response.json().catch(() => ({}));
        const detail = problem.detail || problem.message;
        const fallback = {
            400: 'Girilen bilgileri kontrol edin.',
            403: 'Bu işlem için yetkiniz yok veya oturumunuz sona erdi.',
            404: 'İstenen kayıt bulunamadı.',
            409: 'Kayıt bu işleme uygun değil. Güncel durumunu kontrol edin.',
            502: 'Eski sistemin SOAP hizmetine erişilemedi.',
            503: 'Rapor hazırlama kapasitesi dolu. Biraz sonra tekrar deneyin.'
        };
        throw new Error(errorLabels.get(detail) || fallback[response.status] ||
            `İşlem tamamlanamadı (HTTP ${response.status}).`);
    }
    return response;
}

export async function data(path, body, options) {
    return (await request(path, body, options)).json();
}

export function workspacePath(resource, params = {}) {
    return `/api/workspace/${resource}?${new URLSearchParams(params)}`;
}

export const locale = 'tr-TR';
export const number = new Intl.NumberFormat(locale, {maximumFractionDigits: 0});
const labels = {
    STARTED: 'Başladı', COMPLETED: 'Tamamlandı',
    VEHICLE: 'Araç', HOME: 'Konut', OFFERED: 'Sunuldu', ACCEPTED: 'Kabul edildi', DRAFT: 'Taslak',
    ACTIVE: 'Aktif', EXPIRING: '30 gün içinde sona erecek', EXPIRED: 'Süresi doldu', CANCELLED: 'İptal edildi',
    PENDING: 'Ödeme bekliyor', OVERDUE: 'Gecikmiş', COLLECTIBLE: 'Gecikmiş, tahsil edilebilir', PAID: 'Tahsil edildi',
    OPEN: 'Açık', APPROVED: 'Onaylandı', REJECTED: 'Reddedildi', LOW: 'Düşük', MEDIUM: 'Orta', HIGH: 'Yüksek'
};
export const title = value => labels[value] || '—';

export function money(value, currency) {
    if (value == null) return '—';
    const options = currency ? {style: 'currency', currency} : {};
    return new Intl.NumberFormat(locale, {...options, minimumFractionDigits: 2, maximumFractionDigits: 2})
        .format(value);
}

export function date(value) {
    if (!value) return '—';
    return new Intl.DateTimeFormat(locale, {day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC'})
        .format(new Date(`${value.slice(0, 10)}T00:00:00Z`));
}

export function refreshTime(value) {
    if (!value) return 'Bilinmiyor';
    return new Intl.DateTimeFormat(locale, {
        dateStyle: 'short', timeStyle: 'short', timeZone: 'Europe/Istanbul'
    }).format(new Date(value));
}

export function monthLabel(value, month = 'long') {
    return new Intl.DateTimeFormat(locale, {
        month, ...(month === 'long' ? {year: 'numeric'} : {}), timeZone: 'UTC'
    }).format(value);
}

export function decimal(value) {
    const text = value.trim();
    if (/^\d+(,\d{1,2})?$|^\d{1,3}(\.\d{3})+(,\d{1,2})?$/.test(text)) {
        return Number(text.replaceAll('.', '').replace(',', '.'));
    }
    return /^\d+\.\d{1,2}$/.test(text) ? Number(text) : NaN;
}

export function formError(form) {
    const field = Array.from(form.elements).find(control => control.willValidate &&
        (!control.validity.valid || (control.required && !control.value.trim())));
    if (!field) return '';
    field.focus();
    const label = document.getElementById(field.getAttribute('aria-labelledby'))?.textContent ||
        field.labels?.[0]?.textContent.trim() || 'Alan';
    if (field.validity.typeMismatch) return `${label}: Geçerli bir değer girin.`;
    if (field.validity.patternMismatch) return `${label}: ${field.title || 'İstenen biçimde bir değer girin.'}`;
    if (field.validity.rangeUnderflow || field.validity.rangeOverflow || field.validity.stepMismatch ||
        field.validity.badInput) return `${label}: Geçerli aralıkta bir değer girin.`;
    return field.value.trim() ? `${label}: Girdi uzunluğunu kontrol edin.` : `${label}: Bu alan zorunludur.`;
}

const errorLabels = new Map([
    ['An active policy overlaps this coverage period', 'Bu varlığın aynı dönemde geçerli bir poliçesi var.'],
    ['Non-rejected claims would exceed the insured value', 'Hasar toplamı sigorta bedelini aşamaz.'],
    ['The policy has no recorded insured value', 'Poliçede sigorta bedeli kayıtlı değil.'],
    ['A rejection reason is required', 'Ret gerekçesi girin.'],
    ['Legacy customer lookup failed', 'Eski sistemden müşteri bilgisi alınamadı.'],
    ['Legacy customer name is blank or exceeds 150 characters', 'Eski sistemdeki müşteri adı boş veya 150 karakterden uzun.'],
    ['A vehicle with this VIN already exists', 'Bu şasi numarasıyla kayıtlı bir araç zaten var.'],
    ['Coverage end must be after coverage start', 'Teminat bitiş tarihi başlangıç tarihinden sonra olmalıdır.'],
    ['Only valid offered quotes can be accepted', 'Yalnızca geçerlilik süresi dolmamış teklifler kabul edilebilir.'],
    ['Policy issuance conflicts with an existing policy', 'Bu teklif için zaten bir poliçe düzenlenmiş.'],
    ['Only active policies can be cancelled', 'Yalnızca aktif poliçeler iptal edilebilir.'],
    ['Scheduled payments would exceed the policy premium', 'Planlanan ödemelerin toplamı poliçe primini aşamaz.'],
    ['Only unpaid payments can be marked paid', 'Yalnızca ödenmemiş taksitler için tahsilat kaydedilebilir.'],
    ['Claim report date must be on or after the incident date', 'Bildirim tarihi hasar tarihinden önce olamaz.'],
    ['The incident date is outside the policy coverage period', 'Hasar tarihi poliçenin teminat dönemi dışında.'],
    ['Claim decision must be APPROVED or REJECTED', 'Hasar dosyası için onay veya ret kararı seçin.'],
    ['Only open claims can be decided', 'Yalnızca açık hasar dosyaları sonuçlandırılabilir.'],
    ['This operation requires an active policy', 'Bu işlem için poliçenin aktif olması gerekir.'],
    ['This operation is unavailable on a cancelled policy', 'İptal edilmiş poliçelerde bu işlem yapılamaz.'],
    ['Currency code must be a recognized ISO 4217 code', 'Geçerli bir ISO 4217 para birimi kodu girin.'],
    ['Dates must use years from 0001 through 9999', 'Tarih yılı 0001 ile 9999 arasında olmalıdır.'],
    ['A report section exceeds 10000 rows. Narrow the date range or filter by product.',
        'Bir rapor bölümü 10.000 satırı aşıyor. Tarih aralığını daraltın veya ürün seçin.'],
    ['Choose a processing date on or before today.', 'Bugünü veya daha önceki bir tarihi seçin.'],
    ['The batch job did not complete. Check the application log before rerunning it.',
        'Toplu işlem tamamlanamadı. Tekrar çalıştırmadan önce uygulama günlüğünü inceleyin.']
]);

export function today() {
    const pieces = new Intl.DateTimeFormat('en-CA', {
        dateStyle: 'short', timeZone: 'Europe/Istanbul'
    }).formatToParts();
    const part = name => pieces.find(piece => piece.type === name).value;
    return `${part('year')}-${part('month')}-${part('day')}`;
}
