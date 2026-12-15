<script setup>
defineProps({
    mode: {
        type: String,
        required: true,
        validator: value => ['login', 'register'].includes(value)
    },
    title: { type: String, required: true },
    subtitle: { type: String, required: true },
    wide: { type: Boolean, default: false }
})
</script>

<template>
    <main class="auth-shell" :class="{ 'is-wide': wide }">
        <div class="auth-frame">
            <section class="brand-panel" aria-label="系统品牌介绍">
                <div class="brand-lockup">
                    <svg class="brand-emblem" viewBox="0 0 48 48" aria-hidden="true" xmlns="http://www.w3.org/2000/svg">
                        <rect x="3" y="3" width="42" height="42" rx="13" fill="#ffffff" fill-opacity=".12"/>
                        <path d="M9 29h30l-5 8H14z" fill="#f8fcff"/>
                        <path d="M15 18h15l8 10H19z" fill="#ffd28a"/>
                        <path d="M17 18v-7l8 7" fill="none" stroke="#f8fcff" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
                        <path d="M9 39c3-2 5-2 8 0s5 2 8 0 5-2 8 0 5 2 8 0" fill="none" stroke="#9ee7f4" stroke-width="2.2" stroke-linecap="round"/>
                    </svg>
                    <div class="brand-copy">
                        <p class="brand-title">轮渡码头客运管理系统</p>
                        <p class="brand-en">FERRY TERMINAL PASSENGER SERVICE</p>
                    </div>
                </div>

                <p class="brand-slogan">珠江口水上客运，一键选座从容登船</p>

                <ul class="route-pills" aria-label="运营航线">
                    <li>广州港 ↔ 香港港</li>
                    <li>广州港 ↔ 澳门港</li>
                    <li>深圳港 ↔ 珠海港</li>
                </ul>

                <div class="art-wrap">
                    <svg class="harbor-art" viewBox="0 0 560 244" aria-hidden="true" xmlns="http://www.w3.org/2000/svg">
                        <defs>
                            <linearGradient id="auth-hull" x1="0" y1="0" x2="1" y2="1">
                                <stop offset="0" stop-color="#ffffff"/>
                                <stop offset="1" stop-color="#c7e8f1"/>
                            </linearGradient>
                            <linearGradient id="auth-cabin" x1="0" y1="0" x2="1" y2="1">
                                <stop offset="0" stop-color="#fff8e9"/>
                                <stop offset="1" stop-color="#eeb66d"/>
                            </linearGradient>
                            <linearGradient id="auth-beam" x1="0" y1=".5" x2="1" y2=".5">
                                <stop offset="0" stop-color="#ffd894" stop-opacity=".42"/>
                                <stop offset="1" stop-color="#ffd894" stop-opacity="0"/>
                            </linearGradient>
                        </defs>

                        <circle cx="468" cy="52" r="52" fill="#d97706" fill-opacity=".08"/>
                        <circle cx="468" cy="52" r="28" fill="#f8c77b" fill-opacity=".18"/>
                        <path d="M0 104c82-27 143-15 214-5 80 11 168-14 264-10v72H0z" fill="#8edbea" fill-opacity=".07"/>
                        <g fill="#bceaf2" fill-opacity=".12">
                            <path d="M40 112V86h22v26zM68 112V70h16v42zM90 112V94h27v18z"/>
                            <path d="M386 112V88h18v24zM410 112V73h13v39zM429 112V95h24v17z"/>
                        </g>

                        <path d="M34 75C142 20 305 56 470 28" fill="none" stroke="#dff8ff" stroke-width="2" stroke-linecap="round" stroke-dasharray="4 10" opacity=".48"/>
                        <circle cx="35" cy="75" r="4" fill="#f5b966"/>
                        <circle cx="470" cy="28" r="4" fill="#fff2d8"/>

                        <g class="lighthouse">
                            <path d="M486 112h20l-4 66h-13z" fill="#d7edf4" fill-opacity=".34"/>
                            <path d="M487 131h17l-1 13h-15zM485 157h19l-1 12h-17z" fill="#eb9a62" fill-opacity=".55"/>
                            <path d="M485 111h22l2 12h-26z" fill="#f5c477"/>
                            <path d="M490 101h12v10h-12z" fill="#fff5dd"/>
                            <path d="M489 101l7-8 8 8z" fill="#f2b35f"/>
                            <circle cx="496" cy="103" r="4" fill="#ffe2a4"/>
                            <path d="M492 102L402 60v36z" fill="url(#auth-beam)" opacity=".58"/>
                            <path d="M500 103l30-8v24z" fill="url(#auth-beam)" opacity=".42"/>
                        </g>

                        <g class="ferry">
                            <path d="M68 174h57M48 185h76M88 196h40" fill="none" stroke="#bdebf5" stroke-width="3" stroke-linecap="round" opacity=".5"/>
                            <path d="M152 146h94l-13 34h-65z" fill="url(#auth-hull)"/>
                            <path d="M252 146h104l-16 34h-72z" fill="#d9f0f6"/>
                            <path d="M151 146h211l18-14H158z" fill="#f8fcff"/>
                            <path d="M176 132h145l27 14H160z" fill="#e8a765"/>
                            <path d="M190 105h94c8 0 15 4 20 10l24 17H176z" fill="url(#auth-cabin)"/>
                            <path d="M284 106l30 8 17 18h-47z" fill="#0b4f6c" fill-opacity=".72"/>
                            <path d="M193 114h36v13h-42zM238 114h38v13h-42zM285 114h22l18 13h-44z" fill="#bceaf2" fill-opacity=".82"/>
                            <path d="M220 95h16l5 10h-26z" fill="#f8fcff"/>
                            <path d="M217 94h22" stroke="#eaa55f" stroke-width="3" stroke-linecap="round"/>
                            <path d="M178 150h178l-4 6H182z" fill="#0e7490" fill-opacity=".24"/>
                            <path d="M323 133l38 9 11 12h-55z" fill="#f8fcff"/>
                            <path d="M330 139h24l8 8h-38z" fill="#ffd28a"/>
                        </g>

                        <g class="waves" fill="none" stroke-linecap="round">
                            <path class="wave-a" d="M20 184c30-13 55-13 85 0s55 13 85 0 55-13 85 0 55 13 85 0 55-13 85 0 55 13 85 0" stroke="#a8e8f4" stroke-width="3" opacity=".42"/>
                            <path class="wave-b" d="M0 207c31-11 60-11 91 0s60 11 91 0 60-11 91 0 60 11 91 0 60-11 91 0 60 11 91 0" stroke="#d3f5fb" stroke-width="2.4" opacity=".27"/>
                            <path d="M104 224c42-10 86-10 128 0s90 10 135 0 92-10 145 0" stroke="#8cd8e8" stroke-width="2" opacity=".2"/>
                        </g>
                    </svg>
                </div>

                <ul class="brand-points" aria-label="服务特点">
                    <li>实时选座 · 15 分钟锁票</li>
                    <li>多票退改 · 规则透明</li>
                    <li>票号核验 · 高效登船</li>
                </ul>
            </section>

            <section class="auth-panel" :aria-label="mode === 'login' ? '账号登录' : '乘客注册'">
                <div class="auth-card">
                    <nav class="mode-switch" aria-label="账号入口切换">
                        <router-link
                            to="/login"
                            class="mode-link"
                            :aria-current="mode === 'login' ? 'page' : undefined"
                        >
                            账号登录
                        </router-link>
                        <router-link
                            to="/register"
                            class="mode-link"
                            :aria-current="mode === 'register' ? 'page' : undefined"
                        >
                            乘客注册
                        </router-link>
                    </nav>

                    <header class="card-head">
                        <h1>{{ title }}</h1>
                        <p>{{ subtitle }}</p>
                    </header>

                    <div class="card-body">
                        <slot />
                    </div>

                    <footer v-if="$slots.footer" class="card-footer">
                        <slot name="footer" />
                    </footer>
                </div>
            </section>
        </div>
    </main>
</template>

<style scoped>
.auth-shell {
    position: relative;
    min-height: 100vh;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 28px 40px;
    overflow-x: hidden;
    color: #f1fbff;
    background:
        radial-gradient(ellipse 44% 72% at 88% 8%, rgba(217, 119, 6, 0.17), transparent 68%),
        radial-gradient(circle at 10% 88%, rgba(74, 197, 222, 0.14), transparent 38%),
        linear-gradient(135deg, #072536 0%, #0b4f6c 52%, #0e7490 100%);
}

.auth-shell::before {
    content: '';
    position: absolute;
    inset: 18px;
    border: 1px solid rgba(214, 246, 252, 0.1);
    border-radius: 24px;
    pointer-events: none;
}

.auth-frame {
    position: relative;
    z-index: 1;
    width: min(1180px, 100%);
    display: grid;
    grid-template-columns: minmax(0, 57fr) minmax(0, 43fr);
    gap: clamp(30px, 4vw, 62px);
    align-items: center;
}

.brand-panel {
    min-width: 0;
    color: #f3fbff;
}

.brand-lockup {
    display: flex;
    align-items: center;
    gap: 13px;
}

.brand-emblem {
    width: 48px;
    height: 48px;
    flex: 0 0 auto;
    filter: drop-shadow(0 6px 14px rgba(0, 20, 30, 0.22));
}

.brand-copy {
    min-width: 0;
}

.brand-title {
    margin: 0;
    font-size: 21px;
    font-weight: 700;
    letter-spacing: 0.04em;
    line-height: 1.25;
}

.brand-en {
    margin: 4px 0 0;
    color: #a9d9e6;
    font-size: 10px;
    font-weight: 600;
    letter-spacing: 0.16em;
}

.brand-slogan {
    max-width: 540px;
    margin: 20px 0 14px;
    font-size: clamp(24px, 2.35vw, 32px);
    font-weight: 650;
    line-height: 1.32;
    letter-spacing: 0.02em;
    text-wrap: balance;
}

.route-pills {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin: 0;
    padding: 0;
    list-style: none;
}

.route-pills li {
    padding: 5px 11px;
    border: 1px solid rgba(205, 241, 250, 0.22);
    border-radius: 999px;
    color: #e3f7fc;
    background: rgba(255, 255, 255, 0.065);
    font-size: 12px;
    line-height: 1.4;
    backdrop-filter: blur(4px);
}

.art-wrap {
    max-width: 560px;
    margin: 10px 0 12px;
}

.harbor-art {
    display: block;
    width: 100%;
    height: auto;
    overflow: visible;
}

.wave-a {
    animation: wave-drift 7s ease-in-out infinite alternate;
}

.wave-b {
    animation: wave-drift 9s ease-in-out -2s infinite alternate-reverse;
}

.brand-points {
    display: flex;
    flex-wrap: wrap;
    gap: 9px 22px;
    margin: 0;
    padding: 0;
    list-style: none;
    color: #d7eff6;
    font-size: 13px;
}

.brand-points li {
    position: relative;
    padding-left: 17px;
}

.brand-points li::before {
    content: '';
    position: absolute;
    top: 0.42em;
    left: 0;
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: #f4b969;
    box-shadow: 0 0 0 3px rgba(244, 185, 105, 0.14);
}

.auth-panel {
    min-width: 0;
    display: flex;
    justify-content: flex-end;
}

.auth-card {
    width: 100%;
    max-width: 416px;
    padding: 24px 30px 20px;
    border: 1px solid rgba(255, 255, 255, 0.7);
    border-radius: 14px;
    color: #19313d;
    background: rgba(255, 255, 255, 0.98);
    box-shadow: 0 26px 64px rgba(2, 19, 29, 0.32), 0 3px 10px rgba(2, 19, 29, 0.12);
    animation: card-enter 0.4s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.is-wide .auth-card {
    max-width: 480px;
}

.mode-switch {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 4px;
    padding: 4px;
    margin-bottom: 18px;
    border-radius: 10px;
    background: #edf5f7;
}

.mode-link {
    padding: 8px 10px;
    border-radius: 8px;
    color: #54707c;
    font-size: 13px;
    font-weight: 600;
    text-align: center;
    text-decoration: none;
    transition: color 0.18s ease, background-color 0.18s ease, box-shadow 0.18s ease;
}

.mode-link:hover {
    color: #0b4f6c;
}

.mode-link[aria-current='page'] {
    color: #0b4f6c;
    background: #ffffff;
    box-shadow: 0 2px 8px rgba(12, 65, 84, 0.12);
}

.card-head {
    margin-bottom: 16px;
}

.card-head h1 {
    margin: 0 0 6px;
    color: #102f3e;
    font-size: 24px;
    font-weight: 700;
    line-height: 1.25;
}

.card-head p {
    margin: 0;
    color: #647b86;
    font-size: 13px;
    line-height: 1.55;
}

.card-footer {
    margin-top: 14px;
}

.auth-card :deep(.el-form-item) {
    margin-bottom: 16px;
}

.auth-card :deep(.el-form-item__label) {
    margin-bottom: 6px;
    color: #3d5764;
    font-size: 13px;
    font-weight: 600;
    line-height: 1.3;
}

.auth-card :deep(.el-form-item__error) {
    position: static;
    width: 100%;
    padding-top: 4px;
    line-height: 1.35;
}

.auth-card :deep(.el-input__wrapper) {
    border-radius: 10px;
    background: #fbfdfe;
    box-shadow: 0 0 0 1px #d5e2e8 inset;
    transition: background-color 0.18s ease, box-shadow 0.18s ease;
}

.auth-card :deep(.el-input__wrapper:hover) {
    box-shadow: 0 0 0 1px #9bc5d3 inset;
}

.auth-card :deep(.el-input__wrapper.is-focus) {
    background: #ffffff;
    box-shadow: 0 0 0 1px #0e7490 inset, 0 0 0 3px rgba(14, 116, 144, 0.12);
}

.auth-card :deep(.el-input__inner) {
    height: 40px;
    color: #17313e;
    font-size: 14px;
}

.auth-card :deep(.el-input__count) {
    color: #81959f;
    font-size: 11px;
}

.auth-card :deep(.el-alert) {
    margin-bottom: 10px;
    border-radius: 10px;
}

@keyframes card-enter {
    from {
        opacity: 0;
        transform: translateY(10px);
    }
    to {
        opacity: 1;
        transform: translateY(0);
    }
}

@keyframes wave-drift {
    from {
        transform: translateX(-3px);
    }
    to {
        transform: translateX(4px);
    }
}

@media (min-width: 961px) and (max-height: 760px) {
    .auth-shell {
        padding: 14px 34px;
    }

    .auth-frame {
        gap: 38px;
    }

    .brand-emblem {
        width: 42px;
        height: 42px;
    }

    .brand-slogan {
        margin: 12px 0 10px;
        font-size: 23px;
    }

    .art-wrap {
        max-width: 510px;
        margin: 6px 0 8px;
    }

    .auth-card {
        padding: 17px 28px 15px;
    }

    .mode-switch {
        margin-bottom: 12px;
    }

    .card-head {
        margin-bottom: 11px;
    }

    .card-head h1 {
        margin-bottom: 3px;
        font-size: 22px;
    }

    .card-footer {
        margin-top: 10px;
    }

    .auth-card :deep(.el-form-item) {
        margin-bottom: 12px;
    }

    .auth-card :deep(.el-form-item__label) {
        margin-bottom: 2px;
    }

    .auth-card :deep(.el-input__inner) {
        height: 35px;
    }
}

@media (max-width: 960px) {
    .auth-shell {
        align-items: flex-start;
        padding: 12px 16px 18px;
    }

    .auth-shell::before {
        inset: 8px;
        border-radius: 18px;
    }

    .auth-frame {
        width: min(520px, 100%);
        display: flex;
        flex-direction: column;
        gap: 12px;
    }

    .brand-panel {
        width: 100%;
        height: 110px;
        min-height: 110px;
        padding: 6px 4px 0;
        overflow: hidden;
        text-align: center;
    }

    .brand-lockup {
        justify-content: center;
        gap: 10px;
    }

    .brand-emblem {
        width: 38px;
        height: 38px;
    }

    .brand-title {
        font-size: 18px;
    }

    .brand-en {
        margin-top: 2px;
        font-size: 9px;
        letter-spacing: 0.11em;
    }

    .brand-slogan {
        max-width: none;
        margin: 6px 0 0;
        font-size: 12px;
        font-weight: 500;
        line-height: 1.4;
        letter-spacing: 0;
    }

    .route-pills,
    .art-wrap,
    .brand-points {
        display: none;
    }

    .auth-panel {
        width: 100%;
        justify-content: center;
    }

    .auth-card,
    .is-wide .auth-card {
        max-width: none;
    }
}

@media (max-width: 640px) {
    .auth-shell {
        padding: 10px;
    }

    .brand-panel {
        height: 104px;
        min-height: 104px;
    }

    .brand-title {
        font-size: 17px;
    }

    .auth-card {
        padding: 18px 16px 16px;
    }

    .card-head h1 {
        font-size: 22px;
    }
}

@media (prefers-reduced-motion: reduce) {
    .auth-card {
        animation: none;
    }

    .wave-a,
    .wave-b {
        animation: none;
    }

    .mode-link,
    .auth-card :deep(.el-input__wrapper) {
        transition: none;
    }
}
</style>
