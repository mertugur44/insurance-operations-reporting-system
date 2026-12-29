import {data, date, escape, formError, money, monthLabel, number, refreshTime, request, title, today, workspacePath,
    session, loadSession} from './workspace-api.js';
import {availableActions, showRecord, workflow} from './workflows.js';
import {renderAnalysis} from './analysis.js';

const content = document.querySelector('#content');
const notice = document.querySelector('#notice');
const navigation = document.querySelector('#navigation');
const menu = document.querySelector('#menu-toggle');
const labels = {
    audit: 'İşlem kaydı',
    dashboard: 'Genel Bakış', customers: 'Müşteriler', vehicles: 'Araçlar ve Konutlar', homes: 'Araçlar ve Konutlar',
    quotes: 'Teklifler', policies: 'Poliçeler', payments: 'Ödemeler', claims: 'Hasar Dosyaları', reports: 'Raporlar',
    analysis: 'Akıllı Analiz Merkezi'
};
const lists = {
    customers: {
        description: 'Müşterileri bulun, yeni müşteri veya sigortalanacak varlık ekleyin.',
        buttons: [['import', 'Müşteri kaydı aktar'], ['customer', 'Yeni müşteri']],
        cols: [['FULL_NAME', 'Müşteri'], ['EMAIL', 'E-posta'], ['LEGACY_CUSTOMER_ID', 'Kaynak müşteri no.', 'plain'],
            ['CREATED_ON', 'Kayıt tarihi', 'date']]
    },
    vehicles: {
        description: 'Araç ve konut kayıtlarını yönetin, bu kayıtlar için teklif hazırlayın.',
        buttons: [['vehicle', 'Araç ekle']],
        cols: [['VIN', 'Şasi no.'], ['FULL_NAME', 'Müşteri'], ['MAKE', 'Marka'], ['MODEL', 'Model']]
    },
    homes: {
        description: 'Araç ve konut kayıtlarını yönetin, bu kayıtlar için teklif hazırlayın.',
        buttons: [['home', 'Konut ekle']],
        cols: [['ADDRESS_LINE', 'Adres'], ['FULL_NAME', 'Müşteri'], ['CITY', 'İl'], ['POSTAL_CODE', 'Posta kodu']]
    },
    quotes: {
        description: 'Primleri inceleyin ve teklifleri kabul ederek poliçe düzenleyin.',
        buttons: [['quote', 'Yeni teklif']], status: ['OFFERED', 'ACCEPTED', 'EXPIRED', 'DRAFT'],
        cols: [['REFERENCE_NUMBER', 'Teklif no.'], ['FULL_NAME', 'Müşteri'], ['ASSET_LABEL', 'Sigorta konusu', 'plain'], ['PRODUCT', 'Ürün', 'product'],
            ['STATUS', 'Durum', 'status'], ['AMOUNT', 'Prim', 'money'], ['CREATED_ON', 'Oluşturma tarihi', 'date']]
    },
    policies: {
        description: 'Teminat tarihlerini inceleyin ve poliçe işlemlerini yürütün.',
        status: ['ACTIVE', 'EXPIRING', 'EXPIRED', 'CANCELLED'],
        cols: [['POLICY_NUMBER', 'Poliçe no.'], ['FULL_NAME', 'Müşteri'], ['PRODUCT', 'Ürün', 'product'],
            ['STATUS', 'Durum', 'status'], ['COVERAGE_END_ON', 'Teminat bitişi', 'date'], ['AMOUNT', 'Prim', 'money']]
    },
    payments: {
        description: 'Taksitleri takip edin, geciken ödemeleri inceleyin ve tahsilatları kaydedin.',
        buttons: [['schedule', 'Ödeme planla']], status: ['PENDING', 'OVERDUE', 'COLLECTIBLE', 'PAID'],
        cols: [['REFERENCE_NUMBER', 'Ödeme no.'], ['POLICY_NUMBER', 'Poliçe no.'], ['FULL_NAME', 'Müşteri'],
            ['PRODUCT', 'Ürün', 'product'], ['STATUS', 'Durum', 'status'],
            ['DUE_ON', 'Vade tarihi', 'date'], ['PAID_ON', 'Tahsilat', 'date'], ['AMOUNT', 'Tutar', 'money']]
    },
    claims: {
        description: 'Hasar bildirimi oluşturun, açık dosyaları inceleyin ve kararları kaydedin.',
        buttons: [['claim', 'Hasar bildir']], status: ['OPEN', 'APPROVED', 'REJECTED'],
        cols: [['REFERENCE_NUMBER', 'Hasar dosya no.'], ['POLICY_NUMBER', 'Poliçe no.'], ['FULL_NAME', 'Müşteri'],
            ['PRODUCT', 'Ürün', 'product'], ['STATUS', 'Durum', 'status'],
            ['INCIDENT_ON', 'Hasar tarihi', 'date'], ['REPORTED_ON', 'Bildirim tarihi', 'date'], ['AMOUNT', 'Talep tutarı', 'money']]
    }
};
const tableState = new Map();
let active;
let routeController;
let listController;
let noticeTimer;

function route() {
    const [name, query] = location.hash.slice(1).split('?');
    return {name: Object.hasOwn(labels, name) ? name : 'dashboard', query: new URLSearchParams(query)};
}

function notify(message, error = false) {
    clearTimeout(noticeTimer);
    notice.textContent = message;
    notice.className = 'notice' + (error ? ' error' : '');
    notice.hidden = false;
    noticeTimer = setTimeout(() => { notice.hidden = true; }, 6000);
}

function heading(name, description, actions = '') {
    return `<div class="page-title"><div><h1>${escape(name)}</h1>
        ${description ? `<p class="subtitle">${escape(description)}</p>` : ''}</div>
        ${actions ? `<div class="actions">${actions}</div>` : ''}</div>`;
}

const button = (label, attrs, primary = false) =>
    `<button class="button${primary ? ' primary' : ''}" type="button" ${attrs}>${escape(label)}</button>`;

function errorState(target, error, retry) {
    target.innerHTML = `<div class="state error" role="alert"><p>${escape(error.message)}</p>
        ${button('Tekrar dene', 'data-retry')}</div>`;
    target.querySelector('[data-retry]').addEventListener('click', retry);
}

function navigate(focus = false) {
    routeController?.abort();
    listController?.abort();
    routeController = new AbortController();
    const signal = routeController.signal;
    const target = route();
    active = target.name;
    if (session.role === 'CLAIMS' && !['claims', 'policies'].includes(active)) active = 'claims';
    if (active === 'audit' && session.role !== 'ADMIN') active = 'dashboard';
    document.title = `${labels[active]} | MU Sigorta`;
    document.querySelector('#breadcrumb').textContent = labels[active];
    navigation.querySelectorAll('a').forEach(anchor => {
        if (anchor.getAttribute('href') === '#' + (active === 'homes' ? 'vehicles' : active)) {
            anchor.setAttribute('aria-current', 'page');
        } else {
            anchor.removeAttribute('aria-current');
        }
    });
    navigation.classList.remove('open');
    menu.setAttribute('aria-expanded', 'false');
    if (active === 'dashboard') renderDashboard(signal);
    else if (active === 'reports') renderReports(signal);
    else if (active === 'analysis') renderAnalysis(content, signal);
    else if (active === 'audit') renderAudit(signal);
    else renderList(active, target.query);
    if (focus) {
        content.focus();
        window.scrollTo(0, 0);
    }
}

async function renderDashboard(signal) {
    content.innerHTML = heading('Genel Bakış', 'Portföyünüzü inceleyin ve bekleyen işleri takip edin.',
        '<a class="button" href="#reports">Raporlar</a>' + button('Yeni teklif', 'data-new-quote', true)) +
        '<section id="dashboard-data" class="state" role="status">Portföy yükleniyor…</section>';
    content.querySelector('[data-new-quote]').addEventListener('click', () =>
        workflow('quote', 'quotes', null, message => { notify(message); navigate(); }));
    const panel = document.querySelector('#dashboard-data');
    try {
        const result = await data('/api/workspace/dashboard', undefined, {signal});
        if (signal.aborted) return;
        const totals = result.totals;
        const metrics = [
            ['Yürürlükteki poliçeler', totals.IN_FORCE, 'Teminatı bugün geçerli'],
            ['30 gün içinde sona erecek', totals.EXPIRING, 'Aktif poliçeler'],
            ['Gecikmiş ödemeler', totals.OVERDUE, 'Tahsil edilebilir ödemeler'],
            ['Açık hasar dosyaları', totals.OPEN_CLAIMS, 'Karar bekliyor']
        ];
        panel.className = '';
        panel.removeAttribute('role');
        panel.innerHTML = `
            <dl class="metrics">${metrics.map(([label, value, details]) => `<div class="metric">
                <dt>${label}</dt><dd>${number.format(value)}</dd><small>${details}</small></div>`).join('')}</dl>
            <div class="dashboard-grid">
                <section class="panel">
                    <div class="panel-header"><div><h2>Düzenlenen poliçeler</h2>
                    <p>${date(result.from)} – ${date(result.to)}</p></div>
                    <div class="legend"><span><i class="swatch" aria-hidden="true"></i>Araç</span>
                    <span><i class="swatch home" aria-hidden="true"></i>Konut</span></div></div>
                    ${chart(result.from, result.issues)}
                </section>
                <section class="panel">
                    <div class="panel-header"><h2>Takip Bekleyen İşlemler</h2></div>
                    <ul class="queue-list">
                        ${queue('Süresi dolacak poliçeler', totals.EXPIRING, '#policies?status=EXPIRING')}
                        ${queue('Gecikmiş ödemeler', totals.OVERDUE, '#payments?status=COLLECTIBLE')}
                        ${queue('Açık hasar dosyaları', totals.OPEN_CLAIMS, '#claims?status=OPEN')}
                    </ul>
                    <div class="premium-block"><span>Son 12 Aylık Toplam Prim</span>
                        ${result.premiums.length ? result.premiums.map(row =>
                            `<strong>${escape(money(row.AMOUNT, row.CURRENCY_CODE))}</strong>`).join('') : '<strong>—</strong>'}
                    </div>
                </section>
            </div>
            <section class="panel"><div class="panel-header">
                <div><h2>Son düzenlenen poliçeler</h2></div><a class="button" href="#policies">Poliçeleri gör</a>
            </div>${result.recent.length ? renderTable(result.recent, [
                ['POLICY_NUMBER', 'Poliçe no.'], ['FULL_NAME', 'Müşteri'], ['PRODUCT', 'Ürün', 'product'],
                ['ISSUED_ON', 'Düzenleme tarihi', 'date'], ['STATUS', 'Durum', 'status'], ['AMOUNT', 'Prim', 'money']
            ], 'policies') : '<p class="state">Henüz poliçe düzenlenmedi.</p>'}</section>`;
        bindRows(panel, 'policies', result.recent, lists.policies.cols, message => { notify(message); navigate(); });
    } catch (error) {
        if (!signal.aborted) errorState(panel, error, () => renderDashboard(signal));
    }
}

function queue(label, count, href) {
    return `<li><a href="${href}"><span>${label}</span><strong>${number.format(count)}</strong><small aria-hidden="true">›</small></a></li>`;
}

function chart(from, entries) {
    const [year, month] = from.split('-').map(Number);
    const months = Array.from({length: 12}, (_, index) => {
        const value = new Date(Date.UTC(year, month - 1 + index, 1));
        const key = value.toISOString().slice(0, 7);
        const count = product => Number(entries.find(entry => entry.MONTH_KEY === key && entry.PRODUCT === product)?.POLICY_COUNT || 0);
        return {short: monthLabel(value, 'short'), label: monthLabel(value),
            vehicle: count('VEHICLE'), home: count('HOME')};
    });
    const max = Math.max(4, Math.ceil(Math.max(...months.flatMap(month => [month.vehicle, month.home])) / 4) * 4);
    const column = (value, kind) => `<i class="bar ${kind}" style="--bar-height:${value / max * 100}%"></i>`;
    return `<div class="chart" aria-hidden="true">
        <div class="axis">${[1, .75, .5, .25, 0].map(fraction => `<span>${number.format(max * fraction)}</span>`).join('')}</div>
        <div class="plot"><div class="gridlines"><i></i><i></i><i></i><i></i><i></i></div>
            <div class="bar-series">${months.map(month => `<div class="month-group"
                title="${escape(month.label)}: ${number.format(month.vehicle)} araç, ${number.format(month.home)} konut">
                <div class="bars">${column(month.vehicle, 'vehicle')}${column(month.home, 'home')}</div>
                <span class="month-label">${month.short}</span></div>`).join('')}</div>
        </div></div>
        <details class="chart-data"><summary>Aylık poliçe adetlerini göster</summary>
        <table><thead><tr><th scope="col">Ay</th><th scope="col">Araç</th><th scope="col">Konut</th></tr></thead>
        <tbody>${months.map(month => `<tr><th scope="row">${escape(month.label)}</th><td>${number.format(month.vehicle)}</td><td>${number.format(month.home)}</td></tr>`).join('')}</tbody></table></details>`;
}

function filterOptions(name, label, options, current) {
    return `<label><span id="filter-${name}">${label}</span><select name="${name}" aria-labelledby="filter-${name}">${options.map(([value, text]) =>
        `<option value="${escape(value)}" ${current === value ? 'selected' : ''}>${escape(text)}</option>`).join('')}</select></label>`;
}

const products = [['', 'Tüm ürünler'], ['VEHICLE', 'Araç'], ['HOME', 'Konut']];

function renderList(resource, query) {
    const config = lists[resource];
    const state = tableState.get(resource) || {q: '', product: '', status: '', sort: 'id', direction: 'desc', page: 0};
    if (query.has('status') || query.has('q')) {
        Object.assign(state, {q: query.get('q') || '', status: query.get('status') || '', product: '', page: 0});
    }
    tableState.set(resource, state);
    const actions = (session.role === 'CLAIMS' ? [] : config.buttons || []).map(([action, label], index) =>
        button(label, `data-workflow="${action}"`, index === config.buttons.length - 1)).join('');
    const assets = resource === 'vehicles' || resource === 'homes';
    content.innerHTML = heading(labels[resource], config.description, actions) + (assets ?
        `<nav class="tabs" aria-label="Varlık türü">
            <a href="#vehicles" ${resource === 'vehicles' ? 'aria-current="page"' : ''}>Araçlar</a>
            <a href="#homes" ${resource === 'homes' ? 'aria-current="page"' : ''}>Konutlar</a></nav>` : '') +
        `<section class="panel"><form class="filters" id="list-filters">
        <label class="search">Ara<input type="search" name="q" maxlength="120" value="${escape(state.q)}"
            placeholder="${resource === 'customers' ? 'Ad, e-posta veya kayıt no.' : 'Ad, referans veya kayıt no.'}"></label>
        ${config.status ? filterOptions('status', 'Durum', [['', 'Tüm durumlar'], ...config.status.map(value =>
            [value, title(value)])], state.status) + filterOptions('product', 'Sigorta ürünü', products, state.product) : ''}
        <button class="button" type="submit">Ara</button>
        ${button('Temizle', 'data-clear')}</form><div id="list-results" aria-live="polite" tabindex="-1"></div></section>`;

    const form = document.querySelector('#list-filters');
    const results = document.querySelector('#list-results');
    const load = async (focusSelector) => {
        listController?.abort();
        listController = new AbortController();
        const signal = listController.signal;
        results.setAttribute('aria-busy', 'true');
        results.innerHTML = '<p class="state">Kayıtlar yükleniyor…</p>';
        try {
            const page = await data(workspacePath(resource, {...state, size: 20}), undefined, {signal});
            if (signal.aborted) return;
            const lastPage = Math.max(0, Math.ceil(page.total / page.size) - 1);
            if (state.page > lastPage) {
                state.page = lastPage;
                return load(focusSelector);
            }
            results.removeAttribute('aria-busy');
            if (!page.rows.length) {
                results.innerHTML = '<p class="state">Eşleşen kayıt yok. Aramayı veya filtreleri değiştirin.</p>';
                restoreListFocus(focusSelector);
                return;
            }
            const first = page.page * page.size + 1;
            results.innerHTML = renderTable(page.rows, config.cols, resource, state) +
                `<div class="pager"><span>${number.format(page.total)} kayıttan ${number.format(first)}–${number.format(first + page.rows.length - 1)} arası gösteriliyor</span><div class="actions">
                    ${button('Önceki', `data-page="-1" ${page.page === 0 ? 'disabled' : ''}`)}
                    ${button('Sonraki', `data-page="1" ${first + page.rows.length - 1 >= page.total ? 'disabled' : ''}`)}
                </div></div>`;
            bindRows(results, resource, page.rows, config.cols, saved);
            results.querySelectorAll('[data-page]').forEach(control => control.addEventListener('click', () => {
                state.page += Number(control.dataset.page);
                load(`[data-page="${control.dataset.page}"]:not(:disabled)`);
            }));
            results.querySelectorAll('[data-sort]').forEach(control => control.addEventListener('click', () => {
                const sort = control.dataset.sort;
                Object.assign(state, {sort, direction: state.sort === sort && state.direction === 'asc' ? 'desc' : 'asc', page: 0});
                load(`[data-sort="${sort}"]`);
            }));
            restoreListFocus(focusSelector);
        } catch (error) {
            if (!signal.aborted) {
                results.removeAttribute('aria-busy');
                errorState(results, error, () => load('[data-retry]'));
                restoreListFocus(focusSelector);
            }
        }
    };
    function restoreListFocus(selector) {
        if (selector && document.activeElement === document.body) {
            (results.querySelector(selector) || results).focus({preventScroll: true});
        }
    }
    function saved(message) {
        notify(message);
        if (active === resource) load('[data-row]');
    }
    const apply = () => {
        Object.assign(state, {q: form.elements.q.value.trim(), status: form.elements.status?.value || '',
            product: form.elements.product?.value || '', page: 0});
        load();
    };
    form.addEventListener('submit', event => { event.preventDefault(); apply(); });
    form.querySelectorAll('select').forEach(select => select.addEventListener('change', apply));
    form.querySelector('[data-clear]').addEventListener('click', () => {
        form.elements.q.value = '';
        form.querySelectorAll('select').forEach(select => { select.value = ''; });
        apply();
    });
    content.querySelectorAll('[data-workflow]').forEach(control => control.addEventListener('click',
        () => workflow(control.dataset.workflow, resource, null, saved)));
    load();
}

function renderTable(rows, columns, resource, state) {
    return `<div class="table-scroll" tabindex="0" role="region" aria-label="${escape(labels[resource] || 'Aylık özetler')} tablosu">
        <table><thead><tr>${columns.map(([key, label, kind]) => {
            const sort = key.toLowerCase();
            const canSort = state && kind !== 'plain';
            const selected = canSort && state.sort === sort;
            return `<th scope="col" class="${kind || ''}" ${selected ? `aria-sort="${state.direction === 'asc' ? 'ascending' : 'descending'}"` : ''}>${canSort
                ? `<button data-sort="${sort}">${label}${selected ? `<span class="sort-arrow" aria-hidden="true">${state.direction === 'asc' ? '↑' : '↓'}</span>` : ''}</button>`
                : label}</th>`;
        }).join('')}${resource ? '<th scope="col" class="row-action">İşlemler</th>' : ''}</tr></thead>
        <tbody>${rows.map((row, index) => `<tr>${columns.map(([key, , kind], column) => {
            const value = key === 'POLICY_NUMBER' ? row.DISPLAY_POLICY_NUMBER : row[key];
            if (column === 0 && resource) return `<td><button class="row-link" type="button" data-row="${index}">
                ${escape(value || `#${row.ID}`)}</button></td>`;
            const text = kind === 'money' ? money(value, row.CURRENCY_CODE) : kind === 'date' ? date(value)
                : kind === 'month' ? monthLabel(new Date(`${value}-01T00:00:00Z`))
                : kind === 'count' ? number.format(value) : kind === 'product' ? title(value) : value ?? '—';
            return `<td class="${kind || ''}">${kind === 'status' ?
                `<span class="tag ${escape(value.toLowerCase())}">${escape(title(value))}</span>` : escape(text)}</td>`;
        }).join('')}${resource ? `<td class="row-action">${rowAction(resource, row, index)}</td>` : ''}</tr>`).join('')}</tbody></table></div>`;
}

function rowAction(resource, row, index) {
    const actions = availableActions(resource, row);
    const [action, label] = actions.length === 1 ? actions[0] : ['details', 'Ayrıntıları gör'];
    return `<button class="link-button" data-row="${index}" data-row-action="${action}" type="button">${escape(label)}</button>`;
}

function bindRows(container, resource, rows, columns, done) {
    container.querySelectorAll('[data-row]').forEach(control => control.addEventListener('click', () => {
        const row = rows[Number(control.dataset.row)];
        const action = control.dataset.rowAction;
        if (action && action !== 'details') workflow(action, resource, row, done);
        else showRecord(resource, row, columns, done);
    }));
}

const jobs = [
    {job: 'policy-expiration', heading: 'Poliçe sürelerini kontrol et',
        description: 'Süresi dolan poliçe ve teklifleri günceller, 30 gün içinde dolacak poliçeleri kaydeder.'},
    {job: 'overdue-payments', heading: 'Gecikmiş ödemeleri işaretle',
        description: 'Seçilen tarihten önce vadesi dolan ödenmemiş taksitleri günceller.'},
    {job: 'monthly-summary', heading: 'Aylık özeti güncelle',
        description: 'Seçilen ayın poliçe, ödeme ve hasar toplamlarını yeniden hesaplar.'}
];
const batchStatuses = {
    COMPLETED: 'Tamamlandı',
    STARTING: 'Başlatılıyor',
    STARTED: 'Çalışıyor',
    STOPPING: 'Durduruluyor',
    STOPPED: 'Durduruldu',
    FAILED: 'Başarısız',
    ABANDONED: 'Yarıda kaldı',
    UNKNOWN: 'Bilinmiyor'
};

function batchTime(value) {
    if (!value) return 'Bilinmiyor';
    return Number.isNaN(new Date(value).getTime()) ? 'Bilinmiyor' : refreshTime(value);
}

function batchStatusLabel(status) {
    if (typeof status !== 'string' || !status) return 'Bilinmiyor';
    return batchStatuses[status.toUpperCase()] || status;
}

function formatBatchExecution(entry) {
    if (!entry) return 'Henüz çalışma kaydı yok.';
    const parts = [
        `Son çalışma ${batchTime(entry.startedAt)}`,
        batchStatusLabel(entry.status)
    ];
    if (typeof entry.rowsWritten === 'number' && Number.isFinite(entry.rowsWritten)) {
        parts.push(`${number.format(entry.rowsWritten)} kayıt`);
    }
    return parts.join(' · ');
}

let reportFilters;
let reportDetail = 'DETAILED';
function renderReports(signal) {
    const current = new Date(`${today().slice(0, 7)}-01T00:00:00Z`);
    const previous = new Date(current.getTime() - 86400000);
    const from = new Date(Date.UTC(current.getUTCFullYear() - 1, current.getUTCMonth(), 1));
    reportFilters ||= {from: from.toISOString().slice(0, 10), to: previous.toISOString().slice(0, 10), product: ''};
    content.innerHTML = heading('Raporlar', 'Aylık toplamları inceleyin, rapor indirin ve toplu işlemleri çalıştırın.') + `
        <div class="report-layout">
        <section class="panel"><div class="panel-header"><div><h2>Operasyon raporu</h2>
        <p>Poliçeler, primler, ödemeler, hasar dosyaları ve aylık özetler.</p></div></div>
        <form class="filters" id="report-filters" novalidate>
            <label>Başlangıç tarihi<input required type="date" max="9999-12-30" name="from" value="${escape(reportFilters.from)}"></label>
            <label>Bitiş tarihi<input required type="date" max="9999-12-30" name="to" value="${escape(reportFilters.to)}"></label>
            ${filterOptions('product', 'Sigorta ürünü', products, reportFilters.product)}
            ${filterOptions('detail', 'Rapor kapsamı', [['DETAILED', 'Ayrıntılı'], ['SUMMARY', 'Yalnızca özet']], reportDetail)}
            <button class="button" type="submit">Filtreleri uygula</button>
            ${button('Excel indir', 'data-download="xlsx"', true)}
            ${button('PDF indir', 'data-download="pdf"')}
        </form><p class="report-notes">İki tarih de dahildir. Poliçe ve primler düzenleme, hasarlar bildirim tarihine göre
        hesaplanır. Vadesi gelen ve tahsil edilen ödemeler kendi tarihlerine göre ayrı ayrı toplanır.
        Saatli kayıtlar UTC gününe göre değerlendirilir. Para birimleri ayrı gösterilir.</p>
        <p id="report-error" class="quiet" role="alert" hidden></p></section>
        <section class="panel"><div class="panel-header"><div><h2>Aylık özetler</h2>
        <p>Seçilen aralıktaki tam aylara ait kayıtlı toplu işlem sonuçları.</p></div></div>
        <div id="monthly-data" aria-live="polite"></div></section>
        <section class="panel" ${session.role === 'ADMIN' ? '' : 'hidden'}><div class="panel-header"><div><h2>Toplu işlemler</h2>
        <p>Bağlı Oracle veritabanında toplu işlemleri çalıştırın.</p></div></div>
        <div class="batch-grid">${jobs.map((job, index) => `<section><h3>${escape(job.heading)}</h3><p>${escape(job.description)}</p>
            <p class="quiet" data-batch-status="${escape(job.job)}" aria-live="polite">Son çalışma bilgisi yükleniyor…</p>
            ${button('İşlemi ayarla', `data-batch="${index}"`)}</section>`).join('')}</div></section></div>`;
    const form = document.querySelector('#report-filters');
    const target = document.querySelector('#monthly-data');
    const reportError = document.querySelector('#report-error');
    const batchStatusNodes = new Map(jobs.map(job => [
        job.job,
        content.querySelector(`[data-batch-status="${job.job}"]`)
    ]));
    let revision = 0;
    let batchRevision = 0;
    function filter() {
        const validationError = formError(form);
        if (validationError) {
            reportError.textContent = validationError;
            reportError.hidden = false;
            return null;
        }
        const values = Object.fromEntries(new FormData(form));
        reportError.hidden = values.from <= values.to;
        if (!reportError.hidden) {
            reportError.textContent = 'Başlangıç tarihi bitiş tarihinden sonra olamaz.';
            return null;
        }
        const {detail, ...range} = values;
        reportFilters = range;
        reportDetail = detail;
        return new URLSearchParams(range);
    }
    async function preview() {
        const params = filter();
        if (!params) return;
        const currentRevision = ++revision;
        target.innerHTML = '<p class="state">Özetler yükleniyor…</p>';
        try {
            const rows = await data(workspacePath('monthly', params), undefined, {signal});
            if (signal.aborted || currentRevision !== revision) return;
            target.innerHTML = rows.length ? '<p class="subtitle">Aylık özetler son başarılı toplu işlemin verilerini gösterir. Yenileme saatleri Türkiye saatidir.</p>'
                + renderTable(rows.map(row => ({...row, REFRESHED_AT: refreshTime(row.REFRESHED_AT)})), [
                ['MONTH_KEY', 'Ay', 'month'], ['PRODUCT_TYPE', 'Ürün', 'product'], ['CURRENCY_CODE', 'Para birimi'],
                ['POLICY_COUNT', 'Poliçeler', 'count'], ['PREMIUM_TOTAL', 'Yazılan prim', 'money'],
                ['PAYMENT_DUE_TOTAL', 'Vadesi gelen', 'money'], ['PAYMENT_PAID_TOTAL', 'Tahsilat', 'money'],
                ['CLAIM_COUNT', 'Hasar Dosyaları', 'count'], ['CLAIM_TOTAL', 'Talep tutarı', 'money'],
                ['REFRESHED_AT', 'Son yenileme']
            ]) : '<p class="state">Eşleşen aylık özet yok. Tam bir ay seçin veya aylık özet işlemini çalıştırın.</p>';
        } catch (error) {
            if (!signal.aborted && currentRevision === revision) errorState(target, error, preview);
        }
    }
    form.addEventListener('submit', event => { event.preventDefault(); preview(); });
    form.querySelectorAll('[data-download]').forEach(control => control.addEventListener('click', async () => {
        const params = filter();
        if (!params) return;
        const label = control.textContent;
        control.disabled = true;
        control.textContent = 'Hazırlanıyor…';
        try {
            params.set('detail', reportDetail);
            const response = await request(`/api/reports/operations.${control.dataset.download}?${params}`, undefined, {signal});
            const blob = await response.blob();
            const url = URL.createObjectURL(blob);
            const anchor = document.createElement('a');
            const disposition = response.headers.get('Content-Disposition') || '';
            const encodedName = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1];
            const filename = encodedName ? decodeURIComponent(encodedName) : /filename="([^"]+)"/.exec(disposition)?.[1];
            anchor.href = url;
            anchor.download = filename || `MU-Sigorta-rapor.${control.dataset.download}`;
            document.body.append(anchor);
            anchor.click();
            anchor.remove();
            setTimeout(() => URL.revokeObjectURL(url), 30000);
            notify(`${control.dataset.download === 'xlsx' ? 'Excel' : 'PDF'} raporu indirildi.`);
        } catch (error) {
            if (!signal.aborted) {
                reportError.textContent = error.message;
                reportError.hidden = false;
            }
        } finally {
            control.disabled = false;
            control.textContent = label;
        }
    }));
    async function loadBatchHistory() {
        if (signal.aborted) return;
        const currentRevision = ++batchRevision;
        batchStatusNodes.forEach(node => {
            if (node) node.textContent = 'Son çalışma bilgisi yükleniyor…';
        });
        try {
            const rows = await data('/api/workspace/batch', undefined, {signal});
            if (signal.aborted || currentRevision !== batchRevision) return;
            const byJob = new Map();
            if (Array.isArray(rows)) {
                for (const row of rows) {
                    if (row && typeof row.job === 'string' && !byJob.has(row.job)) {
                        byJob.set(row.job, row);
                    }
                }
            }
            batchStatusNodes.forEach((node, jobName) => {
                if (node) node.textContent = formatBatchExecution(byJob.get(jobName));
            });
        } catch (error) {
            if (signal.aborted || currentRevision !== batchRevision) return;
            batchStatusNodes.forEach(node => {
                if (node) node.textContent = 'Son çalışma bilgisi alınamadı.';
            });
        }
    }
    content.querySelectorAll('[data-batch]').forEach(control => control.addEventListener('click', () =>
        workflow('batch', 'reports', {...jobs[Number(control.dataset.batch)], refreshHistory: loadBatchHistory}, message => {
            notify(message);
            preview();
            loadBatchHistory();
        })));
    preview();
    if (session.role === 'ADMIN') loadBatchHistory();
}

async function renderAudit(signal) {
    content.innerHTML = heading('İşlem kaydı', 'Son 100 işlem') + '<section class="panel" id="audit-log"></section>';
    const panel = document.querySelector('#audit-log');
    try {
        const rows = await data('/api/audit', undefined, {signal});
        if (signal.aborted) return;
        const actions = {QUOTE_ACCEPTED: 'Teklif kabulü', POLICY_CANCELLED: 'Poliçe iptali',
            PAYMENT_RECEIVED: 'Tahsilat', CLAIM_DECIDED: 'Hasar kararı'};
        panel.innerHTML = rows.length ? renderTable(rows.map(row => ({
            ...row, occurredAt: refreshTime(row.occurredAt), actionName: actions[row.actionName] || row.actionName,
            oldStatus: title(row.oldStatus), newStatus: title(row.newStatus)
        })), [['occurredAt', 'Tarih'], ['actor', 'Kullanıcı'], ['actionName', 'İşlem'],
            ['recordId', 'Kayıt no.'], ['oldStatus', 'Önceki durum'], ['newStatus', 'Yeni durum']])
            : '<p class="state">Henüz işlem kaydı yok.</p>';
    } catch (error) {
        if (!signal.aborted) errorState(panel, error, () => renderAudit(signal));
    }
}

menu.addEventListener('click', () => {
    const open = navigation.classList.toggle('open');
    menu.setAttribute('aria-expanded', String(open));
});
document.querySelector('.skip-link').addEventListener('click', event => {
    event.preventDefault();
    content.focus();
});
const workspaceDate = document.querySelector('#workspace-date');
workspaceDate.dateTime = today();
workspaceDate.textContent = date(workspaceDate.dateTime);
try {
    const csrf = await loadSession();
    const form = document.querySelector('#session');
    form.elements._csrf.value = csrf.token;
    const roles = {OPERATIONS: 'Operasyon', CLAIMS: 'Hasar Uzmanı', ADMIN: 'Yönetici'};
    document.querySelector('#user-role').textContent = roles[session.role];
    form.hidden = false;
    navigation.querySelectorAll('a').forEach(link => {
        const page = link.hash.slice(1);
        link.hidden = session.role === 'CLAIMS' ? !['claims', 'policies'].includes(page)
            : page === 'audit' && session.role !== 'ADMIN';
    });
    if (session.role === 'CLAIMS') navigation.querySelectorAll('.nav-label').forEach(label => label.hidden = true);
    window.addEventListener('hashchange', () => navigate(true));
    navigate();
} catch (error) {
    content.textContent = error.message;
}
