import { useState } from 'react';
import { X } from 'lucide-react';
import { Button, IconButton, Badge, Input } from '../components';
import type { ApplicationUrl } from '../types';
import { addressProblem, isUrl, withPrimary, withoutEntry } from '../utils/applicationUrls';
import './ApplicationUrlsEditor.css';

interface ApplicationUrlsEditorProps {
  urls: ApplicationUrl[];
  onChange: (urls: ApplicationUrl[]) => void;
}

/** Editable list of an application's URLs, server names and host names, with one marked primary. */
export default function ApplicationUrlsEditor({ urls, onChange }: ApplicationUrlsEditorProps) {
  const [draft, setDraft] = useState({ url: '', title: '' });
  const [error, setError] = useState('');

  const handleAdd = () => {
    const address = draft.url.trim();
    const problem = addressProblem(address);
    if (problem) {
      setError(problem);
      return;
    }
    if (urls.some((u) => u.url.trim().toLowerCase() === address.toLowerCase())) {
      setError('That address is already in the list');
      return;
    }
    const title = draft.title.trim();
    onChange([...urls, { url: address, title: title || null, primary: urls.length === 0 }]);
    setDraft({ url: '', title: '' });
    setError('');
  };

  return (
    <div>
      {urls.length > 0 && (
        <div className="app-urls-list">
          {urls.map((entry, index) => (
            <div key={index} className="app-urls-row">
              <div className="app-urls-main">
                {isUrl(entry.url) ? (
                  <a href={entry.url} target="_blank" rel="noopener noreferrer" className="link">{entry.url}</a>
                ) : (
                  <span>{entry.url}</span>
                )}
                {entry.title && <span className="app-urls-title"> — {entry.title}</span>}
              </div>
              {entry.primary ? (
                <Badge size="sm">Primary</Badge>
              ) : (
                <button type="button" className="app-urls-make-primary" onClick={() => onChange(withPrimary(urls, index))}>
                  Make primary
                </button>
              )}
              <IconButton icon={X} onClick={() => onChange(withoutEntry(urls, index))} variant="delete" title="Remove" />
            </div>
          ))}
        </div>
      )}
      <div className="technology-input-group app-urls-add">
        <Input
          placeholder="URL, server name or host name"
          value={draft.url}
          onChange={(e) => { setDraft({ ...draft, url: e.target.value }); setError(''); }}
          onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); handleAdd(); } }}
        />
        <Input
          placeholder="Title (optional)"
          value={draft.title}
          onChange={(e) => setDraft({ ...draft, title: e.target.value })}
          onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); handleAdd(); } }}
        />
        <Button type="button" onClick={handleAdd} size="sm">Add</Button>
      </div>
      {error && <div className="app-urls-error">{error}</div>}
    </div>
  );
}
