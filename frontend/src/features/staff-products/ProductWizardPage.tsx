import { Box, Button, Step, StepButton, Stepper, Typography } from '@mui/material';
import { Inventory2 } from '@mui/icons-material';
import { useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { EmptyState } from '@/components/common/States';
import { isCatalogStaff } from '@/api/staffProducts';
import { useAuthStore } from '@/store/authStore';
import BasicsStep from './BasicsStep';
import PhotosStep from './PhotosStep';
import PreviewStep from './PreviewStep';
import VariantsStep from './VariantsStep';
import { readSourcingState } from './sourcingPrefill';

const STEPS = ['About the product', 'Sizes and colours', 'Photos', 'Preview and publish'];

/**
 * The product wizard for administrators and catalog managers: About the product, Sizes and colours, Photos, Preview and publish.
 * The first step saves a draft; the other steps open once it exists. The step is in the address (?step=) so a reload or a shared link comes back to the same place.
 */
const ProductWizardPage = () => {
  const navigate = useNavigate();
  const { id } = useParams<{ id: string }>();
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const { user, isAuthenticated } = useAuthStore();

  if (!(isAuthenticated && isCatalogStaff(user?.roles))) {
    return <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title="Product staff only" body="This area is for administrators and catalog managers." action={<Button variant="contained" onClick={() => navigate('/')}>Home</Button>} />;
  }

  const requested = Number(params.get('step') ?? 0);
  const step = id && Number.isInteger(requested) && requested >= 0 && requested < STEPS.length ? requested : 0;
  const go = (n: number) => setParams({ step: String(n) }, { replace: false });

  return (
    <Box>
      <Button size="small" onClick={() => navigate('/staff/products')} sx={{ mb: 1 }}>← All products</Button>
      <Typography variant="h3" component="h1" gutterBottom>{id ? 'Edit product' : 'Add a product'}</Typography>
      <Stepper nonLinear activeStep={step} alternativeLabel sx={{ mb: 3 }} data-testid="wizard-steps">
        {STEPS.map((label, index) => (
          <Step key={label} completed={!!id && index < step}>
            <StepButton disabled={!id && index > 0} onClick={() => go(index)}>{label}</StepButton>
          </Step>
        ))}
      </Stepper>

      {step === 0 && <BasicsStep productId={id} sourcing={id ? null : readSourcingState(location.state)} onSaved={(saved) => navigate(`/staff/products/${saved}/edit?step=1`)} />}
      {id && step === 1 && <VariantsStep productId={id} />}
      {id && step === 2 && <PhotosStep productId={id} />}
      {id && step === 3 && <PreviewStep productId={id} />}

      {id && step > 0 && (
        <Box sx={{ display: 'flex', justifyContent: 'space-between', mt: 4 }}>
          <Button onClick={() => go(step - 1)}>Back</Button>
          {step < STEPS.length - 1 && <Button variant="contained" onClick={() => go(step + 1)} data-testid="next-step">{step === 1 ? 'Continue to photos' : 'Continue to preview'}</Button>}
        </Box>
      )}
    </Box>
  );
};

export default ProductWizardPage;
