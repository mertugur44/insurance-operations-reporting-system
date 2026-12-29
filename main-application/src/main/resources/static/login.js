const form = document.querySelector('form');
const error = form.querySelector('[role=alert]');
if (new URLSearchParams(location.search).has('error')) {
    error.textContent = 'Kullanıcı adını veya parolayı kontrol edin.';
    error.hidden = false;
}
try {
    const response = await fetch('/csrf');
    if (!response.ok) throw new Error();
    form.elements._csrf.value = (await response.json()).token;
    form.querySelector('button').disabled = false;
} catch {
    error.textContent = 'Oturum başlatılamadı. Sayfayı yenileyin.';
    error.hidden = false;
}
