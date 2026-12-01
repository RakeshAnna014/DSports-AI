import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, Divider, Paper, Stack, Typography } from '@mui/material';
import { CheckCircleOutline, ErrorOutline, WarningAmberOutlined } from '@mui/icons-material';
import { Link as RouterLink } from 'react-router-dom';
import { catalogApi } from '@/api/catalog';
import { staffProductsApi } from '@/api/staffProducts';
import ImageGallery from '@/components/ImageGallery';
import { formatPrice } from '@/lib/productUtils';
import { friendlyError } from './friendlyError';

/** Step 4 and 5: see the product the way customers will, check it is ready, then publish (or archive). */
const PreviewStep = ({ productId }: { productId: string }) => {
  const queryClient = useQueryClient();
  const [confirm, setConfirm] = useState<'publish' | 'archive' | null>(null);
  const [message, setMessage] = useState<{ severity: 'success' | 'error'; text: string } | null>(null);

  const product = useQuery({ queryKey: ['staff-product', productId], queryFn: () => staffProductsApi.get(productId) });
  const price = useQuery({ queryKey: ['staff-product-price', productId], queryFn: () => staffProductsApi.price(productId), retry: false });
  const variants = useQuery({ queryKey: ['staff-product-variants', productId], queryFn: () => staffProductsApi.variants(productId) });
  const brands = useQuery({ queryKey: ['brands'], queryFn: catalogApi.getBrands });
  const categories = useQuery({ queryKey: ['categories'], queryFn: catalogApi.getCategories });

  const changed = () => {
    void queryClient.invalidateQueries({ queryKey: ['staff-product', productId] });
    void queryClient.invalidateQueries({ queryKey: ['staff-products'] });
    void queryClient.invalidateQueries({ queryKey: ['products'] });
  };
  const publish = useMutation({
    mutationFn: () => staffProductsApi.publish(productId),
    onSuccess: () => { setConfirm(null); setMessage({ severity: 'success', text: 'Published. Customers can now see it in the shop, and the AI assistant can recommend it.' }); changed(); },
    onError: (err) => { setConfirm(null); setMessage({ severity: 'error', text: friendlyError(err, 'It could not be published. Please try again.') }); },
  });
  const archive = useMutation({
    mutationFn: () => staffProductsApi.archive(productId),
    onSuccess: () => { setConfirm(null); setMessage({ severity: 'success', text: 'Archived. It is no longer in the shop or in the AI assistant.' }); changed(); },
    onError: (err) => { setConfirm(null); setMessage({ severity: 'error', text: friendlyError(err, 'It could not be archived. Please try again.') }); },
  });

  const p = product.data;
  if (product.isError) return <Alert severity="error">We could not load this product.</Alert>;
  if (!p) return null;
  const sellingPrice = price.data;
  const brand = brands.data?.find((b) => b.id === p.brandId)?.name;
  const category = categories.data?.find((c) => c.id === p.categoryId)?.name;
  const photoCount = p.images?.length ?? 0;
  const checks: { ok: boolean; warn?: boolean; text: string }[] = [
    { ok: !!p.name.trim(), text: 'It has a name' },
    { ok: !!sellingPrice, text: sellingPrice ? `It has a price (${formatPrice(sellingPrice.sellingPrice, sellingPrice.currency)})` : 'It has no price yet. Go back to the first step and enter one.' },
    { ok: photoCount > 0, warn: true, text: photoCount > 0 ? `It has ${photoCount} photo${photoCount === 1 ? '' : 's'}` : 'It has no photos. You can still publish, but products with photos sell better.' },
    { ok: !!p.description?.trim(), warn: true, text: p.description?.trim() ? 'It has a description' : 'It has no description. Customers like to know what they are buying.' },
  ];
  const blocked = !sellingPrice || !p.name.trim();
  const status = p.status;

  return (
    <Box data-testid="preview-step">
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
        <Typography variant="h6">How customers will see it</Typography>
        <Chip size="small" label={status === 'ACTIVE' ? 'Published' : status === 'ARCHIVED' ? 'Archived' : 'Draft'} color={status === 'ACTIVE' ? 'success' : status === 'ARCHIVED' ? 'warning' : 'default'} data-testid="status-chip" />
      </Stack>

      <Paper variant="outlined" sx={{ p: 2, mb: 3 }} data-testid="customer-preview">
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={3}>
          <Box sx={{ width: { md: 360 }, flexShrink: 0 }}><ImageGallery productName={p.name} images={p.images?.map((i) => ({ url: i.url, primary: i.primary }))} /></Box>
          <Box>
            {brand && <Typography variant="subtitle2" color="text.secondary">{brand}</Typography>}
            <Typography variant="h5" fontWeight={700}>{p.name}</Typography>
            {category && <Chip size="small" variant="outlined" label={category} sx={{ mt: 0.5 }} />}
            {sellingPrice && (
              <Stack direction="row" spacing={1.5} alignItems="baseline" sx={{ mt: 2 }}>
                <Typography variant="h4" color="primary.main" fontWeight={700}>{formatPrice(sellingPrice.sellingPrice, sellingPrice.currency)}</Typography>
                {sellingPrice.mrp > sellingPrice.sellingPrice && <Typography color="text.disabled" sx={{ textDecoration: 'line-through' }}>{formatPrice(sellingPrice.mrp, sellingPrice.currency)}</Typography>}
              </Stack>
            )}
            {(variants.data?.length ?? 0) > 1 && (
              <Box sx={{ mt: 2 }}>
                <Typography variant="body2" color="text.secondary" gutterBottom>Choose a version</Typography>
                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                  {variants.data?.map((v) => <Chip key={v.productId} label={v.label} color={v.productId === productId ? 'primary' : 'default'} variant={v.productId === productId ? 'filled' : 'outlined'} />)}
                </Stack>
              </Box>
            )}
            {p.description && <Typography sx={{ mt: 2 }} color="text.secondary">{p.description}</Typography>}
          </Box>
        </Stack>
      </Paper>

      <Typography variant="subtitle1" fontWeight={700} gutterBottom>Ready to publish?</Typography>
      <Stack spacing={0.5} sx={{ mb: 2 }} data-testid="readiness">
        {checks.map((c) => (
          <Stack key={c.text} direction="row" spacing={1} alignItems="center">
            {c.ok ? <CheckCircleOutline color="success" fontSize="small" /> : c.warn ? <WarningAmberOutlined color="warning" fontSize="small" /> : <ErrorOutline color="error" fontSize="small" />}
            <Typography variant="body2">{c.text}</Typography>
          </Stack>
        ))}
      </Stack>
      <Divider sx={{ mb: 2 }} />

      {message && <Alert severity={message.severity} sx={{ mb: 2 }} onClose={() => setMessage(null)} data-testid="publish-message">{message.text}</Alert>}

      {status === 'DRAFT' && (
        <Stack direction="row" spacing={1}>
          <Button variant="contained" size="large" disabled={blocked || publish.isPending} onClick={() => setConfirm('publish')} data-testid="publish">Publish</Button>
          <Button component={RouterLink} to="/staff/products">Save as draft and leave</Button>
        </Stack>
      )}
      {status === 'ACTIVE' && (
        <Stack direction="row" spacing={1}>
          <Button variant="contained" component={RouterLink} to={`/products/${productId}`} data-testid="view-in-shop">View in the shop</Button>
          <Button color="error" onClick={() => setConfirm('archive')} data-testid="archive">Archive</Button>
          <Button component={RouterLink} to="/staff/products">Back to the list</Button>
        </Stack>
      )}
      {status === 'ARCHIVED' && <Alert severity="info">This product is archived. It is not in the shop and cannot be changed. To sell it again, copy it from the product list.</Alert>}

      <Dialog open={confirm !== null} onClose={() => setConfirm(null)}>
        <DialogTitle>{confirm === 'publish' ? 'Publish this product?' : 'Archive this product?'}</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {confirm === 'publish'
              ? 'It becomes visible to every customer and to the AI assistant straight away. You can still change its details afterwards.'
              : 'It disappears from the shop and from the AI assistant. An archived product cannot be published again; copy it from the list to sell it again.'}
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirm(null)}>Not yet</Button>
          <Button variant="contained" color={confirm === 'publish' ? 'primary' : 'error'} disabled={publish.isPending || archive.isPending}
            onClick={() => (confirm === 'publish' ? publish.mutate() : archive.mutate())} data-testid="confirm-status-change">{confirm === 'publish' ? 'Publish' : 'Archive'}</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

export default PreviewStep;
