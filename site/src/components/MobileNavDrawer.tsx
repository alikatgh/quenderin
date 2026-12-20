import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { BookOpen, ChevronRight, Download, Menu, Sparkles, X } from 'lucide-react';

export interface NavItem {
  href: string;
  label: string;
  i18nKey?: string;
  external?: boolean;
  languageLink?: boolean;
}

interface MobileNavDrawerProps {
  currentSlug: string;
  items: NavItem[];
}

export default function MobileNavDrawer({ currentSlug, items }: MobileNavDrawerProps) {
  const [open, setOpen] = useState(false);
  const closeBtnRef = useRef<HTMLButtonElement | null>(null);
  const triggerRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    if (!open) return;
    closeBtnRef.current?.focus();
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        triggerRef.current?.focus();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open]);

  const isActive = (href: string) => {
    const clean = href
      .replace(/^\.\//, '')
      .replace(/\/$/, '')
      .replace(/\.html$/, '');
    if ((clean === '' || clean === 'index') && currentSlug === 'index') return true;
    return clean === currentSlug;
  };

  return (
    <>
      <button
        ref={triggerRef}
        type="button"
        className="q-mobile-trigger"
        aria-label="Open navigation menu"
        aria-expanded={open}
        aria-controls="q-mobile-drawer"
        onClick={() => setOpen(true)}
      >
        <Menu size={20} strokeWidth={2} aria-hidden="true" />
      </button>

      {open &&
        typeof document !== 'undefined' &&
        createPortal(
          <>
            <div
              className="q-drawer-backdrop"
              aria-hidden="true"
              onClick={() => {
                setOpen(false);
                triggerRef.current?.focus();
              }}
            />
            <aside
              id="q-mobile-drawer"
              className="q-drawer-panel"
              role="dialog"
              aria-modal="true"
              aria-label="Site navigation"
            >
              <div className="q-drawer-head">
                <a href="./" className="brand q-drawer-brand" onClick={() => setOpen(false)}>
                  <span className="brand-mark" aria-hidden="true" />
                  <span className="brand-name" style={{ fontWeight: 600 }}>
                    Quenderin
                  </span>
                </a>
                <button
                  ref={closeBtnRef}
                  type="button"
                  className="q-drawer-close"
                  aria-label="Close navigation menu"
                  onClick={() => {
                    setOpen(false);
                    triggerRef.current?.focus();
                  }}
                >
                  <X size={20} strokeWidth={2} aria-hidden="true" />
                </button>
              </div>

              <nav className="q-drawer-links" aria-label="Mobile navigation">
                {items.map((item) => {
                  const active = isActive(item.href);
                  return (
                    <a
                      key={item.href}
                      href={item.href}
                      className="q-drawer-link"
                      aria-current={active ? 'page' : undefined}
                      rel={item.external ? 'noopener' : undefined}
                      data-language-link={item.languageLink ? '' : undefined}
                      onClick={() => setOpen(false)}
                    >
                      <span data-i18n={item.i18nKey}>{item.label}</span>
                      <ChevronRight
                        size={16}
                        strokeWidth={1.8}
                        aria-hidden="true"
                        style={{ opacity: 0.6 }}
                      />
                    </a>
                  );
                })}
              </nav>

              <div className="q-drawer-foot">
                <a
                  href="download"
                  data-language-link=""
                  className="btn btn-primary"
                  style={{ width: '100%', gap: '0.45rem', textDecoration: 'none' }}
                  onClick={() => setOpen(false)}
                >
                  <Download size={16} aria-hidden="true" />
                  <span data-i18n="nav.download">Download Quenderin</span>
                </a>
                <div style={{ display: 'flex', gap: '0.5rem' }}>
                  <a
                    href="models"
                    data-language-link=""
                    className="btn btn-ghost"
                    style={{ flex: 1, gap: '0.35rem', fontSize: '0.84rem', textDecoration: 'none' }}
                    onClick={() => setOpen(false)}
                  >
                    <Sparkles size={15} aria-hidden="true" />
                    <span data-i18n="nav.models">Models</span>
                  </a>
                  <a
                    href="docs/"
                    data-language-link=""
                    className="btn btn-ghost"
                    style={{ flex: 1, gap: '0.35rem', fontSize: '0.84rem', textDecoration: 'none' }}
                    onClick={() => setOpen(false)}
                  >
                    <BookOpen size={15} aria-hidden="true" />
                    <span data-i18n="nav.docs">Docs</span>
                  </a>
                </div>
              </div>
            </aside>
          </>,
          document.body
        )}
    </>
  );
}
