import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Chip, InputAdornment, Paper, Stack, TextField, Typography } from '@mui/material';
import { useNavigate } from 'react-router-dom';
import { staffProductsApi } from '@/api/staffProducts';
import { formatPrice } from '@/lib/productUtils';
import { friendlyError } from './friendlyError';

const STATUS = { DRAFT: 'Draft', ACTIVE: 'Published', ARCHIVED: 'Archived' } as Record<string, string>;

/** Step 2: other sizes, weights or colours of the same product. Each one has its own SKU, price and stock; photos are shared unless one is given its own. */
const VariantsStep = ({ productId }: { productId: string }) => {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [label, setLabel] = useState('');
  const [mrp, setMrp] = useState('');
  const [price, setPrice] = useState('');
  const [stock, setStock] = useState('0');
  const [touched, setTouched] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [added, setAdded] = useState<string | null>(null);

  const variants = useQuery({ queryKey: ['staff-product-variants', productId], queryFn: () => staffProductsApi.variants(productId) });

  const problem = (() => {
    if (!label.trim()) return 'Say which size, weight or colour this one is.';
    if (!(Number(price) > 0)) return 'Enter the selling price.';
    if (!(Number(mrp) >= Number(price))) return 'The MRP cannot be lower than the selling price.';
    const n = Number(stock);
    if (!(Number.isInteger(n) && n >= 0 && n <= 100000)) return 'Enter how many you have, from 0 to 100000.';
    return null;
  })();

  const add = useMutation({
    mutationFn: () => staffProductsApi.addVariant(productId, { variantLabel: label.trim(), mrp: Number(mrp), sellingPrice: Number(price), startingStock: Number(stock) }),
    onSuccess: (created) => {
      setAdded(created.product.name);
      setError(null); setLabel(''); setMrp(''); setPrice(''); setStock('0'); setTouched(false);
      void queryClient.invalidateQueries({ queryKey: ['staff-product-variants'] });
      void queryClient.invalidateQueries({ queryKey: ['staff-products'] });
    },
    onError: (err) => setError(friendlyError(err, 'We could not add that one. Please check the details and try again.')),
  });

  const list = variants.data ?? [];
  return (
    <Box data-testid="variants-step">
      <Typography variant="h6" gutterBottom>Sizes, weights or colours</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        If this product comes in more than one version, add each one here. Customers pick the version on the product page. Photos are shared by all versions unless you give one its own on the Photos step.
        If there is only one version, skip this step.
      </Typography>

      {list.length > 1 || (list.length === 1 && list[0].label) ? (
        <Stack spacing={1} sx={{ mb: 3 }} data-testid="variant-list">
          {list.map((v) => (
            <Paper key={v.productId} variant="outlined" sx={{ p: 1.5 }}>
              <Stack direction="row" justifyContent="space-between" alignItems="center" spacing={1}>
                <Box>
                  <Typography variant="body1" component="div" fontWeight={700}>{v.label || 'This product'} {v.productId === productId && <Chip size="small" label="You are editing this one" sx={{ ml: 1 }} />}</Typography>
                  <Typography variant="caption" color="text.secondary">{v.sku} · {STATUS[v.status] ?? v.status} · {v.price ? formatPrice(v.price.sellingPrice, v.price.currency) : 'No price'}</Typography>
                </Box>
                {v.productId !== productId && <Button size="small" onClick={() => navigate(`/staff/products/${v.productId}/edit`)}>Edit this one</Button>}
              </Stack>
            </Paper>
          ))}
        </Stack>
      ) : (
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }} data-testid="no-variants">This product has only one version so far.</Typography>
      )}

      <Typography variant="subtitle1" fontWeight={700} gutterBottom>Add another version</Typography>
      <Box component="form" noValidate onSubmit={(e) => { e.preventDefault(); setTouched(true); if (!problem) add.mutate(); }}>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'flex-start' }}>
          <TextField label="Size, weight or colour" value={label} onChange={(e) => setLabel(e.target.value)} inputProps={{ maxLength: 40 }} helperText="For example: Size 6" />
          <TextField label="Selling price" value={price} onChange={(e) => setPrice(e.target.value)} InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ inputMode: 'decimal' }} />
          <TextField label="MRP" value={mrp} onChange={(e) => setMrp(e.target.value)} InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ inputMode: 'decimal' }} />
          <TextField label="How many do you have?" value={stock} onChange={(e) => setStock(e.target.value)} inputProps={{ inputMode: 'numeric' }} />
          <Button type="submit" variant="outlined" disabled={add.isPending} sx={{ mt: { sm: 1 } }} data-testid="add-variant">Add this version</Button>
        </Stack>
        {touched && problem && <Alert severity="warning" sx={{ mt: 2 }} data-testid="variant-problem">{problem}</Alert>}
        {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
        {added && <Alert severity="success" sx={{ mt: 2 }} onClose={() => setAdded(null)} data-testid="variant-added">Added. It is saved as a draft, like this product. Open it from the list above to add its own details.</Alert>}
      </Box>
    </Box>
  );
};

export default VariantsStep;
