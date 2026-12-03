import { useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Chip, Paper, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography } from '@mui/material';
import { DownloadOutlined, Inventory2, UploadFileOutlined } from '@mui/icons-material';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { EmptyState } from '@/components/common/States';
import { isCatalogStaff, staffProductsApi, type BulkReport } from '@/api/staffProducts';
import { useAuthStore } from '@/store/authStore';
import { friendlyError } from './friendlyError';

const MAX_BYTES = 1024 * 1024;

/**
 * Add many products from a spreadsheet (CSV). Download the template, fill it in, choose the file and check it: every row is reported with what to fix.
 * Only a file with no problems can be added, and then every row becomes a DRAFT (nothing is published). Photos are added afterwards in the product wizard.
 */
const BulkAddPage = () => {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const { user, isAuthenticated } = useAuthStore();
  const allowed = isAuthenticated && isCatalogStaff(user?.roles);
  const [file, setFile] = useState<File | null>(null);
  const [report, setReport] = useState<BulkReport | null>(null);
  const [error, setError] = useState<string | null>(null);

  const template = useMutation({
    mutationFn: () => staffProductsApi.bulkTemplate(),
    onSuccess: (blob) => {
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'dsports-products-template.csv';
      link.click();
      URL.revokeObjectURL(url);
    },
    onError: (err) => setError(friendlyError(err, 'The template could not be downloaded. Please try again.')),
  });
  const run = useMutation({
    mutationFn: (commit: boolean) => staffProductsApi.bulk(file as File, commit),
    onSuccess: (result) => {
      setError(null);
      setReport(result);
      if (result.committed) void queryClient.invalidateQueries({ queryKey: ['staff-products'] });
    },
    onError: (err) => setError(friendlyError(err, 'The file could not be checked. Please try again.')),
  });

  if (!allowed) {
    return <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title="Product staff only" body="This area is for administrators and catalog managers." action={<Button variant="contained" onClick={() => navigate('/')}>Home</Button>} />;
  }

  const choose = (chosen: File | undefined) => {
    setReport(null);
    setError(null);
    if (!chosen) return;
    if (chosen.size > MAX_BYTES) { setFile(null); setError('That file is larger than 1 MB. Please split it into smaller files.'); return; }
    if (!/\.csv$/i.test(chosen.name) && chosen.type !== 'text/csv') { setFile(null); setError('Please choose a CSV file. In your spreadsheet use Save As > CSV UTF-8.'); return; }
    setFile(chosen);
  };

  const clean = !!report && !report.committed && report.fileProblems.length === 0 && report.problemRows === 0 && report.rows.length > 0;
  return (
    <Box data-testid="bulk-page">
      <Button size="small" onClick={() => navigate('/staff/products')} sx={{ mb: 1 }}>← All products</Button>
      <Typography variant="h3" component="h1" gutterBottom>Add many products from a file</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
        Fill in a spreadsheet and add up to 200 products at once. Each one is saved as a draft that customers cannot see. You add the photos, sizes and colours afterwards by opening each product from the list.
      </Typography>

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Typography variant="subtitle1" fontWeight={700}>1. Get the template</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
          It has one column for each detail. Sport, category and brand must match the names already in the shop. Prices are plain numbers (1299 or 1299.50). Separate search words with semicolons. Leave the SKU empty and we make one. Delete the example row.
        </Typography>
        <Button variant="outlined" startIcon={<DownloadOutlined />} onClick={() => template.mutate()} disabled={template.isPending} data-testid="bulk-template">Download the template</Button>
      </Paper>

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Typography variant="subtitle1" fontWeight={700}>2. Choose your file and check it</Typography>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1 }} flexWrap="wrap" useFlexGap>
          <Button variant="outlined" startIcon={<UploadFileOutlined />} onClick={() => input.current?.click()} data-testid="bulk-choose">Choose a CSV file</Button>
          <input ref={input} type="file" hidden accept=".csv,text/csv" data-testid="bulk-input" onChange={(e) => { choose(e.target.files?.[0]); e.target.value = ''; }} />
          <Typography variant="body2" color="text.secondary">{file ? file.name : 'No file chosen'}</Typography>
          <Button variant="contained" disabled={!file || run.isPending} onClick={() => run.mutate(false)} data-testid="bulk-check">{run.isPending && !run.variables ? 'Checking…' : 'Check the file'}</Button>
        </Stack>
      </Paper>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)} data-testid="bulk-error">{error}</Alert>}

      {report && report.fileProblems.length > 0 && (
        <Alert severity="error" sx={{ mb: 2 }} data-testid="bulk-file-problems">
          <b>The file cannot be used yet.</b>
          {report.fileProblems.map((p) => <Box key={p} component="span" sx={{ display: 'block' }}>{p}</Box>)}
        </Alert>
      )}

      {report?.committed && (
        <Alert severity="success" sx={{ mb: 2 }} data-testid="bulk-done" action={<Button color="inherit" size="small" component={RouterLink} to="/staff/products">See the drafts</Button>}>
          {report.created} draft{report.created === 1 ? '' : 's'} added. Open each one from the list to add photos and publish it.
        </Alert>
      )}

      {report && !report.committed && report.fileProblems.length === 0 && (
        <Alert severity={clean ? 'success' : 'warning'} sx={{ mb: 2 }} data-testid="bulk-summary">
          {clean
            ? `All ${report.okRows} row${report.okRows === 1 ? '' : 's'} look good. Nothing has been added yet.`
            : `${report.problemRows} row${report.problemRows === 1 ? ' has' : 's have'} a problem and ${report.okRows} look good. Fix the file and check it again: nothing is added until every row is right.`}
        </Alert>
      )}

      {report && report.rows.length > 0 && (
        <TableContainer component={Paper} variant="outlined" sx={{ mb: 2 }}>
          <Table size="small" aria-label="Row by row report">
            <TableHead><TableRow><TableCell>Row</TableCell><TableCell>Product</TableCell><TableCell>Result</TableCell></TableRow></TableHead>
            <TableBody>
              {report.rows.map((r) => (
                <TableRow key={r.row} data-testid="bulk-row" data-status={r.status}>
                  <TableCell>{r.row}</TableCell>
                  <TableCell>{r.name || '(no name)'}</TableCell>
                  <TableCell>
                    {r.status === 'PROBLEM'
                      ? <Box>{r.problems.map((p) => <Typography key={p} variant="body2" color="error">{p}</Typography>)}</Box>
                      : <Chip size="small" color="success" label={r.status === 'CREATED' ? 'Added as a draft' : 'Looks good'} />}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}

      {clean && file && (
        <Box>
          <Typography variant="subtitle1" fontWeight={700} gutterBottom>3. Add them</Typography>
          <Button variant="contained" size="large" disabled={run.isPending} onClick={() => run.mutate(true)} data-testid="bulk-commit">
            {run.isPending ? 'Adding…' : `Add ${report?.okRows} draft${report?.okRows === 1 ? '' : 's'}`}
          </Button>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>All of them are added together, or none if something goes wrong.</Typography>
        </Box>
      )}
    </Box>
  );
};

export default BulkAddPage;
