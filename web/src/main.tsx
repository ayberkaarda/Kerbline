import { createRoot } from 'react-dom/client';
import './styles/fonts.css';
import './styles/tokens.css';
import './styles/base.css';
import { App } from './app/App';
import { StartFailed } from './app/PageNotFound';
import { loadConfig } from './config';

async function start() {
  // Asked for early, because the first text appears only after the settings.
  void document.fonts.load('1rem Barlow');
  void document.fonts.load('600 1rem Barlow');
  const root = createRoot(document.getElementById('root') as HTMLElement);
  try {
    root.render(<App config={await loadConfig()} />);
  } catch {
    root.render(<StartFailed />);
  }
}

void start();
