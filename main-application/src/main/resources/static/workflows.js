import {data, date, decimal, escape, formError, money, number, title, today, workspacePath, session} from './workspace-api.js';

const dialog = document.querySelector('#dialog');
let activeRequest;
let pending = false;
let opener;

dialog.addEventListener('cancel', event => {
    if (pending) event.preventDefault();
});
dialog.addEventListener('close', () => {
    activeRequest?.abort();
    if (opener?.isConnected) opener.focus();
});

function frame(heading, message, html) {
    if (!dialog.open) opener = document.activeElement;
    activeRequest?.abort();
    activeRequest = new AbortController();
    const signal = activeRequest.signal;
    dialog.innerHTML = `
        <div class="dialog-head">
            <div><h2 id="dialog-title">${escape(heading)}</h2>${message ? `<p class="subtitle">${escape(message)}</p>` : ''}</div>
        </div><div class="dialog-body">${html}</div>`;
    if (!dialog.open) dialog.showModal();
    else (dialog.querySelector('input:not([type=hidden]), select') || dialog.querySelector('[data-back]'))?.focus();
    return signal;
}

function field(name, label, type = 'text', attributes = '', value = '') {
    return `<label class="field">${escape(label)}
        <input name="${name}" type="${type}" ${attributes} value="${escape(value)}"></label>`;
}

function select(name, label, choices) {
    return `<label class="field"><span id="workflow-${name}">${escape(label)}</span>
        <select name="${name}" aria-labelledby="workflow-${name}" required>${choices
        .map(([value, text]) => `<option value="${escape(value)}">${escape(text)}</option>`).join('')}</select></label>`;
}

const picker = () => `<div class="picker">
    <label class="field" for="record-search">Kayıt bul</label>
    <div class="picker-controls">
        <label class="field"><span class="sr-only">Kayıtlarda ara</span><input type="search" id="record-search"></label>
        <button type="button" class="button" data-picker-search>Bul</button>
    </div>
    <label class="field"><span id="picker-label" data-picker-label>Kayıt</span>
    <select name="recordId" aria-labelledby="picker-label" required></select></label>
    <p class="quiet" data-picker-state aria-live="polite"></p>
</div>`;

function installPicker(form, source, signal, status = '') {
    const container = form.querySelector('.picker');
    if (!container) return;
    const search = container.querySelector('input');
    const options = container.querySelector('select');
    const message = container.querySelector('[data-picker-state]');
    let requestId = 0;
    async function update() {
        const resource = source();
        const current = ++requestId;
        const label = {customers: 'Müşteri', vehicles: 'Araç', homes: 'Konut', policies: 'Poliçe'}[resource];
        container.querySelector('[data-picker-label]').textContent = label;
        search.placeholder = `${label} ara`;
        options.disabled = true;
        options.innerHTML = '<option value="">Yükleniyor…</option>';
        message.textContent = 'Kayıtlar yükleniyor…';
        try {
            const params = {q: search.value.trim(), size: 20};
            if (status) params.status = status;
            const page = await data(workspacePath(resource, params), undefined, {signal});
            if (requestId !== current || signal.aborted) return;
            options.innerHTML = '<option value="">Kayıt seçin</option>' + page.rows.map(row => {
                const description = {
                    customers: `${row.FULL_NAME} · #${row.ID}`,
                    vehicles: `${row.MAKE} ${row.MODEL} · ${row.VIN} · ${row.FULL_NAME}`,
                    homes: `${row.CITY} · ${row.ADDRESS_LINE} · ${row.FULL_NAME}`,
                    policies: `${row.DISPLAY_POLICY_NUMBER} · ${row.FULL_NAME}`
                }[resource];
                return `<option value="${escape(row.ID)}">${escape(description)}</option>`;
            }).join('');
            options.disabled = false;
            message.textContent = !page.total ? 'Eşleşen kayıt yok.' : page.total > page.rows.length
                ? 'İlk 20 sonuç gösteriliyor. Diğer kayıtlar için aramayı daraltın.' : '';
        } catch (error) {
            if (requestId === current && !signal.aborted) message.textContent = error.message;
        }
    }
    container.querySelector('[data-picker-search]').addEventListener('click', update);
    search.addEventListener('keydown', event => {
        if (event.key === 'Enter') {
            event.preventDefault();
            update();
        }
    });
    form.querySelector('[name=productOptions]')?.addEventListener('change', () => {
        search.value = '';
        update();
    });
    update();
}

const amountField = (name, label) =>
    field(name, label, 'text', 'required inputmode="decimal" data-amount placeholder="0,00"');
const isoDate = (name, label, value = '') => field(name, label, 'date', 'required max="9999-12-31"', value);
const currencyNames = new Intl.DisplayNames('tr-TR', {type: 'currency'});
const commonCurrencies = ['TRY', 'EUR', 'USD', 'GBP'];
const currencies = [...commonCurrencies, ...Intl.supportedValuesOf('currency')
    .filter(code => !commonCurrencies.includes(code))].map(code => [code, `${code} · ${currencyNames.of(code)}`]);

export function availableActions(resource, row) {
    if (session.role === 'CLAIMS' && resource !== 'claims') return [];
    switch (resource) {
        case 'customers': return [['vehicle', 'Araç ekle'], ['home', 'Konut ekle']];
        case 'vehicles':
        case 'homes': return [['quote', 'Teklif oluştur']];
        case 'quotes': return row.STATUS === 'OFFERED' ? [['issue', 'Poliçe düzenle']] : [];
        case 'policies':
            if (row.STATUS === 'ACTIVE') return [['schedule', 'Ödeme planla'], ['claim', 'Hasar bildir'], ['cancel', 'Poliçeyi iptal et']];
            return row.STATUS === 'EXPIRED' ? [['claim', 'Hasar bildir']] : [];
        case 'payments': return ['PENDING', 'OVERDUE'].includes(row.STATUS) && row.POLICY_STATUS !== 'CANCELLED'
            ? [['pay', 'Tahsil et']] : [];
        case 'claims': return row.STATUS === 'OPEN' && session.role !== 'OPERATIONS'
            ? [['decision', 'Hasar dosyasını sonuçlandır']] : [];
        default: return [];
    }
}

export function showRecord(resource, row, columns, done) {
    const recordName = row.REFERENCE_NUMBER || row.DISPLAY_POLICY_NUMBER || row.FULL_NAME || `Kayıt no. ${row.ID}`;
    const detail = [...columns, ...[
        ['LEGACY_CUSTOMER_ID', 'Kaynak müşteri no.'], ['INSURED_VALUE', 'Sigorta bedeli'],
        ['AGE_YEARS', row.PRODUCT === 'HOME' ? 'Bina yaşı' : 'Araç yaşı', 'count'],
        ['PREVIOUS_CLAIMS', 'Önceki hasar sayısı', 'count'], ['LOCATION_RISK', 'Konum riski'],
        ['COVERAGE_START_ON', 'Teminat başlangıcı', 'date'], ['CANCELLED_ON', 'İptal tarihi', 'date'],
        ['PAID_ON', 'Tahsilat tarihi'], ['POSTAL_CODE', 'Posta kodu'], ['REJECTION_REASON', 'Ret gerekçesi']
    ].filter(([key]) => row[key] != null && !columns.some(([column]) => column === key))];
    frame(recordName, '', `<dl class="details">${detail.map(([key, label, kind]) =>
        `<dt>${escape(label)}</dt><dd>${escape(kind === 'money' || key === 'INSURED_VALUE' ? money(row[key], row.CURRENCY_CODE)
            : kind === 'date' || key === 'PAID_ON' ? date(row[key]) : kind === 'count' ? number.format(row[key])
            : kind === 'status' || kind === 'product' || key === 'LOCATION_RISK' ? title(row[key])
            : key === 'POLICY_NUMBER' ? row.DISPLAY_POLICY_NUMBER : row[key] ?? '—')}</dd>`).join('')}</dl>
        <div class="actions" style="margin-top:16px">${availableActions(resource, row).map(([name, label]) =>
            `<button class="button ${name === 'cancel' ? '' : 'primary'}" data-action="${name}">${escape(label)}</button>`).join('')}
        ${row.DISPLAY_POLICY_NUMBER && resource !== 'policies'
            ? `<a class="button" href="#policies?q=${encodeURIComponent(row.DISPLAY_POLICY_NUMBER)}">Poliçeyi görüntüle</a>` : ''}
        <button type="button" class="button" data-back autofocus>Kapat</button></div>`);
    dialog.querySelector('[data-back]').addEventListener('click', () => dialog.close());
    dialog.querySelectorAll('[data-action]').forEach(button => button.addEventListener('click',
        () => workflow(button.dataset.action, resource, row, done)));
    dialog.querySelector('a')?.addEventListener('click', () => dialog.close());
}

export function workflow(action, resource, row, done) {
    const fixedId = row?.ID;
    const reference = row?.DISPLAY_POLICY_NUMBER || row?.FULL_NAME || (row ? `kayıt no. ${row.ID}` : '');
    const product = resource === 'homes' ? 'HOME' : 'VEHICLE';
    const currentDate = today();
    const spec = {};

    switch (action) {
        case 'customer':
            Object.assign(spec, {heading: 'Yeni müşteri', button: 'Müşteri oluştur', endpoint: () => '/api/customers',
                fields: field('fullName', 'Ad soyad', 'text', 'required maxlength="150"') +
                    field('email', 'E-posta (isteğe bağlı)', 'email', 'maxlength="254"'), success: 'Müşteri kaydedildi.'});
            break;
        case 'import':
            Object.assign(spec, {heading: 'Müşteri kaydı aktar', message: 'Kaynak sistemdeki müşteri numarasını girin.',
                button: 'Kaydı aktar', fields: field('legacyId', 'Kaynak müşteri numarası', 'number', 'required min="1" step="1"'),
                endpoint: values => `/api/customers/import/${values.legacyId}`, success: 'Müşteri kullanıma hazır.'});
            break;
        case 'vehicle':
        case 'home': {
            const vehicle = action === 'vehicle';
            Object.assign(spec, {heading: vehicle ? 'Araç ekle' : 'Konut ekle', message: reference, button: 'Kaydet',
                endpoint: values => `/api/customers/${fixedId || values.recordId}/${vehicle ? 'vehicles' : 'homes'}`,
                source: () => 'customers', fields: (fixedId ? '' : picker()) + (vehicle
                    ? field('vin', 'Şasi numarası', 'text', 'required minlength="17" maxlength="17" pattern="[A-HJ-NPR-Z0-9]{17}" title="17 karakterli şasi numarası girin (büyük harf ve rakam)."') +
                        `<div class="form-columns">${field('make', 'Marka', 'text', 'required maxlength="60"')}${field('model', 'Model', 'text', 'required maxlength="60"')}</div>`
                    : field('addressLine', 'Adres', 'text', 'required maxlength="200"') +
                        `<div class="form-columns">${field('city', 'İl', 'text', 'required maxlength="100"')}${field('postalCode', 'Posta kodu (isteğe bağlı)', 'text', 'maxlength="20"')}</div>`),
                success: vehicle ? 'Araç eklendi.' : 'Konut eklendi.'});
            break;
        }
        case 'quote':
            Object.assign(spec, {heading: 'Yeni teklif', message: reference, button: 'Hesapla ve kaydet',
                endpoint: values => `/api/${(values.productOptions || product) === 'HOME' ? 'homes' : 'vehicles'}/${fixedId || values.recordId}/quotes`,
                source: form => (form.elements.productOptions?.value || product) === 'HOME' ? 'homes' : 'vehicles',
                fields: (fixedId ? '' : select('productOptions', 'Sigorta ürünü', [['VEHICLE', 'Araç'], ['HOME', 'Konut']]) + picker()) +
                    `<div class="form-columns">${amountField('insuredValue', 'Sigorta bedeli')}${select('currencyCode', 'Para birimi', currencies)}</div>
                    ${field('ageYears', 'Araç yaşı (yıl)', 'number', 'required min="0" max="2147483647" step="1"')}
                    <div data-rating></div>`, success: 'Teklif oluşturuldu.'});
            break;
        case 'issue':
            Object.assign(spec, {heading: 'Poliçe düzenle', message: `${row.REFERENCE_NUMBER} · ${money(row.AMOUNT, row.CURRENCY_CODE)}`,
                button: 'Teklifi kabul et ve poliçeyi düzenle', endpoint: () => `/api/quotes/${fixedId}/accept`,
                fields: `<div class="form-columns">${isoDate('coverageStartOn', 'Teminat başlangıcı', currentDate)}
                    ${isoDate('coverageEndOn', 'Teminat bitişi')}</div>`, success: 'Poliçe düzenlendi.'});
            break;
        case 'schedule':
        case 'claim': {
            const payment = action === 'schedule';
            Object.assign(spec, {heading: payment ? 'Ödeme planla' : 'Hasar bildir', message: reference,
                button: payment ? 'Ödeme planla' : 'Hasar bildir', source: () => 'policies', status: payment ? 'ACTIVE' : '',
                endpoint: values => `/api/policies/${fixedId || values.recordId}/${payment ? 'payments' : 'claims'}`,
                fields: (fixedId ? '' : picker()) + (payment ? amountField('amount', 'Ödeme tutarı') +
                    isoDate('dueOn', 'Vade tarihi', currentDate) :
                    `<div class="form-columns">${field('incidentOn', 'Hasar tarihi', 'date', `required max="${currentDate}"`)}
                        ${field('reportedOn', 'Bildirim tarihi', 'date', `required max="${currentDate}"`, currentDate)}</div>` +
                    amountField('claimedAmount', 'Talep tutarı')),
                success: payment ? 'Ödeme planlandı.' : 'Hasar bildirimi kaydedildi.'});
            break;
        }
        case 'pay':
            Object.assign(spec, {heading: 'Tahsilatı kaydet', message: `${reference} için ${money(row.AMOUNT, row.CURRENCY_CODE)} tutarındaki tahsilat kaydedilsin mi?`,
                button: 'Tahsilatı onayla', endpoint: () => `/api/payments/${fixedId}/pay`, success: 'Tahsilat kaydedildi.'});
            break;
        case 'cancel':
            Object.assign(spec, {heading: 'Poliçeyi iptal et', message: `${reference} numaralı poliçe iptal edilsin mi? Bu poliçeye yeni ödeme veya hasar bildirimi eklenemez.`,
                button: 'Poliçeyi iptal et', destructive: true, endpoint: () => `/api/policies/${fixedId}/cancel`, success: 'Poliçe iptal edildi.'});
            break;
        case 'decision':
            Object.assign(spec, {heading: 'Hasar dosyasını sonuçlandır', message: `${row.REFERENCE_NUMBER} · ${money(row.AMOUNT, row.CURRENCY_CODE)}. Bu karar kesindir.`,
                button: 'Kararı onayla', endpoint: () => `/api/claims/${fixedId}/decision`,
                fields: select('status', 'Karar', [['', 'Karar seçin'], ['APPROVED', 'Onayla'], ['REJECTED', 'Reddet']])
                    + field('reason', 'Ret gerekçesi', 'text', 'maxlength="500" disabled'),
                success: 'Hasar dosyasının kararı kaydedildi.'});
            break;
        case 'batch': {
            const month = row.job === 'monthly-summary';
            Object.assign(spec, {heading: row.heading, message: row.description, button: 'Toplu işlemi çalıştır',
                endpoint: () => '/api/workspace/batch', fields: field('period', month ? 'Özet ayı' : 'İşlem tarihi',
                    month ? 'month' : 'date', `required max="${month ? currentDate.slice(0, 7) : currentDate}"`,
                    month ? currentDate.slice(0, 7) : currentDate),
                payload: values => ({job: row.job, period: values.period}),
                success: result => `${result.executionId} numaralı toplu işlem tamamlandı. ${number.format(Object.values(result.rowsWritten)
                    .reduce((sum, count) => sum + count, 0))} kayıt yazıldı.`});
            break;
        }
        default: return;
    }

    const signal = frame(spec.heading, spec.message, `<form novalidate>${spec.fields || ''}
        <p class="field-error" role="alert" hidden></p><div class="actions">
        <button type="button" class="button" data-back>${action === 'cancel' ? 'Poliçeyi koru' : 'Kapat'}</button>
        <button type="submit" class="button ${spec.destructive ? 'destructive' : 'primary'}">${escape(spec.button)}</button>
        </div></form>`);
    const form = dialog.querySelector('form');
    if (action === 'decision') {
        const reason = form.elements.reason;
        reason.closest('label').hidden = true;
        form.elements.status.addEventListener('change', () => {
            const rejected = form.elements.status.value === 'REJECTED';
            reason.closest('label').hidden = reason.disabled = !rejected;
            reason.required = rejected;
        });
    }
    form.querySelector('[data-back]').addEventListener('click', () => dialog.close());
    if (spec.source) installPicker(form, () => spec.source(form), signal, spec.status);
    if (action === 'quote') {
        const updateRating = () => {
            const isHome = (form.elements.productOptions?.value || product) === 'HOME';
            form.elements.ageYears.labels[0].firstChild.textContent = isHome ? 'Bina yaşı (yıl)' : 'Araç yaşı (yıl)';
            form.querySelector('[data-rating]').innerHTML = isHome
                ? select('locationRisk', 'Konum riski', [['LOW', 'Düşük'], ['MEDIUM', 'Orta'], ['HIGH', 'Yüksek']])
                : field('previousClaims', 'Önceki hasar sayısı', 'number', 'required min="0" max="2147483647" step="1"', '0');
        };
        form.querySelector('[name=productOptions]')?.addEventListener('change', updateRating);
        updateRating();
    }
    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (pending) return;
        const values = Object.fromEntries(new FormData(form));
        const problem = form.querySelector('[role=alert]');
        const amount = form.querySelector('[data-amount]');
        let validationError = formError(form);
        if (!validationError && form.elements.recordId && !values.recordId) {
            validationError = 'Devam etmek için bir kayıt seçin.';
        }
        if (!validationError && amount) {
            const parsed = decimal(amount.value);
            if (!(parsed >= 0.01 && parsed <= 9999999999.99)) {
                amount.focus();
                validationError = '0,01 ile 9.999.999.999,99 arasında bir tutar girin.';
            } else {
                values[amount.name] = parsed;
            }
        }
        if (validationError) {
            problem.textContent = validationError;
            problem.hidden = false;
            return;
        }
        const payload = spec.payload ? spec.payload(values) : Object.fromEntries(Object.entries(values)
            .filter(([key, value]) => value !== '' && !['recordId', 'productOptions', 'legacyId'].includes(key))
            .map(([key, value]) => [key, typeof value === 'number' || form.elements[key].type === 'number'
                ? Number(value) : value.trim()]));
        problem.hidden = true;
        pending = true;
        dialog.querySelectorAll('button').forEach(button => button.disabled = true);
        const submit = form.querySelector('[type=submit]');
        submit.textContent = 'İşleniyor…';
        try {
            const result = await data(spec.endpoint(values), payload);
            pending = false;
            dialog.close();
            done(typeof spec.success === 'function' ? spec.success(result) : spec.success);
        } catch (error) {
            if (action === 'batch') row.refreshHistory?.();
            problem.textContent = error.message;
            problem.hidden = false;
        } finally {
            pending = false;
            dialog.querySelectorAll('button').forEach(button => button.disabled = false);
            submit.textContent = spec.button;
        }
    });
}
