import { useEffect, useState } from 'react';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, FormControlLabel, MenuItem, Paper, Stack,
  Table, TableBody, TableCell, TableContainer, TableHead, TablePagination, TableRow, TextField, Typography,
} from '@mui/material';
import { AddCircleOutline, Inventory2, UploadFileOutlined } from '@mui/icons-material';
import { useNavigate } from 'react-router-dom';
import { catalogApi } from '@/api/catalog';
import { getApiErrorMessage } from '@/api/errors';
import { isCatalogStaff, staffProductsApi, type StaffProductRow } from '@/api/staffProducts';
import { EmptyState, ErrorState } from '@/components/common/States';
import { useAuthStore } from '@/store/authStore';
import { mediaUrl } from '@/lib/mediaUrl';
import { formatPrice } from '@/lib/productUtils';
import ProductHistoryDialog from './ProductHistoryDialog';

const STATUS_LABEL = { DRAFT: 'Draft', PUBLISHED: 'Published', ARCHIVED: 'Archived' } as const;
const STATUS_COLOR = { DRAFT: 'default', PUBLISHED: 'success', ARCHIVED: 'warning' } as const;

/**
 * The staff product list for administrators and catalog managers: every product (drafts and archived too) with its status, price and stock,
 * search, filters, a low-stock mark, and edit, copy, archive and history. The server checks the role on every request.
 */
const StaffProductsPage = () => {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { user, isAuthenticated } = useAuthStore();
  const allowed = isAuthenticated && isCatalogStaff(user?.roles);

  const [typed, setTyped] = useState('');
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('');
  const [sportId, setSportId] = useState('');
  const [brandId, setBrandId] = useState('');
  const [lowStock, setLowStock] = useState(false);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [message, setMessage] = useState<{ severity: 'success' | 'error'; text: string } | null>(null);
  const [toArchive, setToArchive] = useState<StaffProductRow | null>(null);
  const [historyOf, setHistoryOf] = useState<StaffProductRow | null>(null);

  useEffect(() => {
    const timer = setTimeout(() => { setSearch(typed.trim()); setPage(0); }, 300);
    return () => clearTimeout(timer);
  }, [typed]);

  const sports = useQuery({ queryKey: ['sports'], queryFn: catalogApi.getSports, enabled: allowed });
  const brands = useQuery({ queryKey: ['brands'], queryFn: catalogApi.getBrands, enabled: allowed });
  const list = useQuery({
    queryKey: ['staff-products', { search, status, sportId, brandId, lowStock, page, size }],
    queryFn: () => staffProductsApi.overview({ search: search || undefined, status: status || undefined, sportId: sportId || undefined, brandId: brandId || undefined, lowStock: lowStock || undefined, page, size }),
    enabled: allowed,
    placeholderData: keepPreviousData,
  });
  const refresh = () => void queryClient.invalidateQueries({ queryKey: ['staff-products'] });

  const duplicate = useMutation({
    mutationFn: (id: string) => staffProductsApi.duplicate(id),
    onSuccess: (created) => navigate(`/staff/products/${created.product.id}/edit`),
    onError: (err) => setMessage({ severity: 'error', text: getApiErrorMessage(err, 'The product could not be copied. Set a price on it first, then try again.') }),
  });
  const archive = useMutation({
    mutationFn: (id: string) => staffProductsApi.archive(id),
    onSuccess: () => { setMessage({ severity: 'success', text: `${toArchive?.name} is archived and no longer in the shop.` }); setToArchive(null); refresh(); },
    onError: (err) => { setMessage({ severity: 'error', text: getApiErrorMessage(err, 'The product could not be archived.') }); setToArchive(null); },
  });

  if (!allowed) {
    return <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title="Product staff only" body="This area is for administrators and catalog managers." action={<Button variant="contained" onClick={() => navigate('/')}>Home</Button>} />;
  }

  const rows = list.data?.items ?? [];
  const filtered = !!(search || status || sportId || brandId || lowStock);

  return (
    <Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'center' }} spacing={1} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="h3" component="h1">Products</Typography>
          <Typography variant="body2" color="text.secondary">Add, change, publish and archive the products in the shop. Only published products are visible to customers.</Typography>
        </Box>
        <Stack direction="row" spacing={1}>
          <Button variant="outlined" startIcon={<UploadFileOutlined />} onClick={() => navigate('/staff/products/bulk')} data-testid="bulk-add">Add many from a file</Button>
          <Button variant="contained" startIcon={<AddCircleOutline />} onClick={() => navigate('/staff/products/new')} data-testid="add-product">Add a product</Button>
        </Stack>
      </Stack>

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} sx={{ mb: 2 }} alignItems={{ md: 'center' }}>
        <TextField size="small" label="Search by name or SKU" value={typed} onChange={(e) => setTyped(e.target.value)} sx={{ minWidth: 240 }} inputProps={{ maxLength: 100 }} />
        <TextField select size="small" label="Status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }} sx={{ minWidth: 140 }}>
          <MenuItem value="">All</MenuItem>
          <MenuItem value="DRAFT">Draft</MenuItem>
          <MenuItem value="PUBLISHED">Published</MenuItem>
          <MenuItem value="ARCHIVED">Archived</MenuItem>
        </TextField>
        <TextField select size="small" label="Sport" value={sportId} onChange={(e) => { setSportId(e.target.value); setPage(0); }} sx={{ minWidth: 150 }}>
          <MenuItem value="">All sports</MenuItem>
          {(sports.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
        </TextField>
        <TextField select size="small" label="Brand" value={brandId} onChange={(e) => { setBrandId(e.target.value); setPage(0); }} sx={{ minWidth: 150 }}>
          <MenuItem value="">All brands</MenuItem>
          {(brands.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.name}</MenuItem>)}
        </TextField>
        <FormControlLabel control={<Checkbox checked={lowStock} onChange={(e) => { setLowStock(e.target.checked); setPage(0); }} />} label="Low stock only" />
      </Stack>

      {message && <Alert severity={message.severity} sx={{ mb: 2 }} onClose={() => setMessage(null)} data-testid="staff-products-message">{message.text}</Alert>}
      {list.isError && <ErrorState body="We could not load the products." onRetry={() => void list.refetch()} />}
      {list.data && rows.length === 0 && (
        <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title={filtered ? 'No products match' : 'No products yet'}
          body={filtered ? 'Try a different search or clear the filters.' : 'Add your first product to get started.'} />
      )}

      {rows.length > 0 && (
        <Paper variant="outlined">
          <TableContainer>
            <Table size="small" aria-label="Products">
              <TableHead>
                <TableRow>
                  <TableCell>Product</TableCell><TableCell>Status</TableCell><TableCell>Sport / brand</TableCell>
                  <TableCell align="right">Price</TableCell><TableCell align="right">In stock</TableCell><TableCell align="right">Actions</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {rows.map((row) => (
                  <TableRow key={row.id} hover data-testid="staff-product-row">
                    <TableCell>
                      <Stack direction="row" spacing={1.5} alignItems="center">
                        <Box component="img" src={mediaUrl(row.imageUrl, 'thumb') ?? undefined} alt="" sx={{ width: 44, height: 44, objectFit: 'contain', borderRadius: 1, bgcolor: 'action.hover', visibility: row.imageUrl ? 'visible' : 'hidden' }} />
                        <Box>
                          <Typography variant="body2" fontWeight={700}>{row.name}{row.variantLabel ? ` · ${row.variantLabel}` : ''}</Typography>
                          <Typography variant="caption" color="text.secondary">{row.sku}</Typography>
                        </Box>
                      </Stack>
                    </TableCell>
                    <TableCell><Chip size="small" label={STATUS_LABEL[row.status]} color={STATUS_COLOR[row.status]} /></TableCell>
                    <TableCell><Typography variant="body2">{row.sport}</Typography><Typography variant="caption" color="text.secondary">{row.brand}</Typography></TableCell>
                    <TableCell align="right">{row.sellingPrice === null ? <Typography variant="body2" color="text.disabled">No price</Typography> : formatPrice(row.sellingPrice, 'INR')}</TableCell>
                    <TableCell align="right">
                      {row.availableQuantity === null ? <Typography variant="body2" color="text.disabled">–</Typography> : row.availableQuantity}
                      {row.lowStock && <Chip size="small" color="warning" label="Low stock" sx={{ ml: 1 }} data-testid="low-stock-badge" />}
                    </TableCell>
                    <TableCell align="right">
                      <Stack direction="row" spacing={0.5} justifyContent="flex-end" flexWrap="wrap">
                        <Button size="small" onClick={() => navigate(`/staff/products/${row.id}/edit`)} data-testid="edit-product">Edit</Button>
                        <Button size="small" disabled={duplicate.isPending} onClick={() => duplicate.mutate(row.id)} data-testid="duplicate-product">Copy</Button>
                        <Button size="small" onClick={() => setHistoryOf(row)} data-testid="product-history">History</Button>
                        {row.status !== 'ARCHIVED' && <Button size="small" color="error" onClick={() => setToArchive(row)} data-testid="archive-product">Archive</Button>}
                      </Stack>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          <TablePagination component="div" count={list.data?.total ?? 0} page={page} onPageChange={(_, p) => setPage(p)} rowsPerPage={size}
            rowsPerPageOptions={[10, 25, 50, 100]} onRowsPerPageChange={(e) => { setSize(Number(e.target.value)); setPage(0); }} />
        </Paper>
      )}

      <Dialog open={!!toArchive} onClose={() => setToArchive(null)}>
        <DialogTitle>Archive this product?</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {toArchive?.name} will disappear from the shop and from the AI assistant. This cannot be undone here: an archived product stays archived. Orders already placed are not affected.
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setToArchive(null)}>Keep it</Button>
          <Button color="error" variant="contained" disabled={archive.isPending} onClick={() => toArchive && archive.mutate(toArchive.id)} data-testid="confirm-archive">Archive</Button>
        </DialogActions>
      </Dialog>
      <ProductHistoryDialog productId={historyOf?.id ?? null} name={historyOf?.name ?? ''} onClose={() => setHistoryOf(null)} />
    </Box>
  );
};

export default StaffProductsPage;
