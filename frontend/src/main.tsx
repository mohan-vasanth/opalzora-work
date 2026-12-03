import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource/lato/300.css';
import '@fontsource/lato/400.css';
import '@fontsource/lato/700.css';
import '@fontsource/lato/900.css';
import './styles/opalzora.css';
import './styles/additions.css';
import './admin/admin.css';
import { App } from './App';
import { loadApi } from './api';

const root = createRoot(document.getElementById('root')!);

loadApi().then((api) => {
  root.render(
    <StrictMode>
      <App api={api} />
    </StrictMode>,
  );
});
