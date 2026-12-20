import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { ExternalLink } from 'lucide-react';

interface CardModel {
  id: string;
  name: string;
  href: string;
  famClass: string;
  role: string;
  size: string;
  ram: string;
  quant: string;
  recommended: boolean;
}

function readVisibleModels(explorer: Element): CardModel[] {
  const rows = Array.from(explorer.querySelectorAll('tbody tr[data-model-id]'));
  const result: CardModel[] = [];
  for (const row of rows) {
    if (row.hasAttribute('hidden')) continue;
    const cells = row.querySelectorAll('td');
    if (cells.length < 5) continue;
    const link = cells[0].querySelector('a');
    const fam = cells[0].querySelector('.model-fam');
    const famClass = fam ? fam.className : 'model-fam';
    result.push({
      id: row.getAttribute('data-model-id') || '',
      name: (link?.textContent || cells[0].textContent || '').trim(),
      href: link?.getAttribute('href') || '#',
      famClass,
      role: (cells[1].textContent || '').trim(),
      size: (cells[2].textContent || '').trim(),
      ram: (cells[3].textContent || '').trim(),
      quant: (cells[4].textContent || '').trim(),
      recommended: row.classList.contains('recommended'),
    });
  }
  return result;
}

/**
 * React 19 mobile catalog card island:
 * Observes the curated catalog table inside `[data-catalog-explorer]` (which stays intact
 * for SEO crawlers, zero-JS fallback, and `generate_website_catalog.py --check`), and
 * renders crisp, single-column mobile cards on `< 768px` that stay live-synced with search,
 * hardware tier chips, and 12-language switching.
 */
export default function MobileCatalogBridge() {
  const [mountEl, setMountEl] = useState<HTMLElement | null>(null);
  const [models, setModels] = useState<CardModel[]>([]);

  useEffect(() => {
    const explorer = document.querySelector('[data-catalog-explorer]');
    if (!explorer) return;
    const tableWrap = explorer.querySelector('.table-wrap');
    if (!tableWrap || !tableWrap.parentElement) return;

    let container = explorer.querySelector('.q-mobile-catalog-cards') as HTMLElement | null;
    if (!container) {
      container = document.createElement('div');
      container.className = 'q-mobile-catalog-cards';
      tableWrap.insertAdjacentElement('afterend', container);
    }
    explorer.classList.add('q-catalog-mobile-enhanced');
    setMountEl(container);

    const sync = () => setModels(readVisibleModels(explorer));
    sync();

    const observer = new MutationObserver(sync);
    const tbody = explorer.querySelector('tbody');
    if (tbody) {
      observer.observe(tbody, {
        attributes: true,
        attributeFilter: ['hidden', 'class'],
        childList: true,
        subtree: true,
        characterData: true,
      });
    }
    const onLang = () => window.setTimeout(sync, 50);
    document.addEventListener('quenderin:language', onLang);

    return () => {
      observer.disconnect();
      document.removeEventListener('quenderin:language', onLang);
    };
  }, []);

  if (!mountEl || models.length === 0) return null;

  return createPortal(
    <>
      {models.map((m) => (
        <article
          key={m.id}
          className="q-model-card"
          style={
            m.recommended
              ? { borderColor: 'var(--accent-border)', background: 'var(--accent-soft)' }
              : undefined
          }
        >
          <div className="q-model-card-top">
            <a href={m.href} rel="noopener" className="q-model-card-name">
              <span className={m.famClass} aria-hidden="true" />
              <span>{m.name}</span>
              <ExternalLink
                size={13}
                strokeWidth={1.9}
                aria-hidden="true"
                style={{ opacity: 0.65, flexShrink: 0 }}
              />
            </a>
            {m.recommended && <span className="model-badge">Recommended</span>}
          </div>
          <div className="q-model-card-role">{m.role}</div>
          <div className="q-model-card-specs">
            <span>{m.size}</span>
            <span>·</span>
            <span>{m.ram}</span>
            <span>·</span>
            <span>{m.quant}</span>
          </div>
        </article>
      ))}
    </>,
    mountEl
  );
}
