"""RS256 mode: the AI service verifies access tokens with the backend's published public keys (JWKS) and accepts nothing else in that mode."""
import json
import time
import uuid

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa

from app.auth import jwt as auth
from app.errors import ApiException
from tests.conftest import JWT_AUDIENCE, JWT_ISSUER, JWT_SECRET, USER_ID, make_settings, make_token

URL = "http://backend.test/.well-known/jwks.json"


def _pair():
    private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    return private, private.public_key()


def _jwk(public, kid):
    data = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(public))
    data.update({"kid": kid, "use": "sig", "alg": "RS256"})
    return data


class _FakeClient:
    """What PyJWKClient does, from a fixed key set (no network): pick the key by the token's kid."""
    def __init__(self, *keys):
        self.set = jwt.PyJWKSet.from_dict({"keys": list(keys)})

    def get_signing_key_from_jwt(self, token):
        kid = jwt.get_unverified_header(token).get("kid")
        for key in self.set.keys:
            if key.key_id == kid:
                return key
        raise jwt.PyJWKClientError(f"Unable to find a signing key that matches: {kid!r}")


def _rs(private, kid="k1", **claims):
    now = int(time.time())
    body = {"sub": USER_ID, "roles": ["CUSTOMER"], "iss": JWT_ISSUER, "aud": JWT_AUDIENCE, "iat": now, "exp": now + 600, "jti": str(uuid.uuid4()), **claims}
    return jwt.encode(body, private, algorithm="RS256", headers={"kid": kid})


@pytest.fixture
def mode(monkeypatch):
    private, public = _pair()
    monkeypatch.setattr(auth, "_jwks_client", lambda url: _FakeClient(_jwk(public, "k1")))
    return private, public, make_settings(JWT_JWKS_URL=URL)


def test_an_rs256_token_signed_by_the_published_key_is_accepted(mode):
    private, _, settings = mode
    principal = auth.verify_token(_rs(private), settings)
    assert str(principal.user_id) == USER_ID and principal.roles == ("CUSTOMER",)


def test_a_token_from_another_private_key_or_an_unknown_kid_is_refused(mode):
    _, _, settings = mode
    stranger, _ = _pair()
    for token in (_rs(stranger), _rs(stranger, kid="unknown")):
        with pytest.raises(ApiException) as e:
            auth.verify_token(token, settings)
        assert e.value.status == 401


def test_an_hmac_token_is_refused_in_rs256_mode_even_with_the_shared_secret_or_the_public_key_bytes(mode):
    _, public, settings = mode
    der = public.public_numbers().n.to_bytes(256, 'big')   # key material used as an HMAC secret: the classic algorithm-confusion forgery
    for forged in (make_token(),):
        with pytest.raises(ApiException):
            auth.verify_token(forged, settings)
    confusion = jwt.encode({"sub": USER_ID, "roles": ["ADMIN"], "iss": JWT_ISSUER, "aud": JWT_AUDIENCE, "exp": int(time.time()) + 600}, der, algorithm="HS256", headers={"kid": "k1"})
    with pytest.raises(ApiException):
        auth.verify_token(confusion, settings)


def test_expired_wrong_issuer_and_wrong_audience_are_refused_in_rs256_mode(mode):
    private, _, settings = mode
    with pytest.raises(ApiException) as expired:
        auth.verify_token(_rs(private, exp=int(time.time()) - 5), settings)
    assert expired.value.code == "TOKEN_EXPIRED"
    for bad in ({"iss": "someone-else"}, {"aud": "another-service"}):
        with pytest.raises(ApiException):
            auth.verify_token(_rs(private, **bad), settings)


def test_an_rs256_token_is_refused_when_the_service_runs_in_shared_secret_mode(mode):
    private, _, _ = mode
    with pytest.raises(ApiException):
        auth.verify_token(_rs(private), make_settings())


def test_the_none_algorithm_is_refused_in_both_modes(mode):
    _, _, settings = mode
    unsigned = jwt.encode({"sub": USER_ID, "iss": JWT_ISSUER, "aud": JWT_AUDIENCE, "exp": int(time.time()) + 600}, None, algorithm="none")
    for s in (settings, make_settings()):
        with pytest.raises(ApiException):
            auth.verify_token(unsigned, s)


def test_an_unreachable_key_set_fails_closed_as_a_401(monkeypatch):
    class Down:
        def get_signing_key_from_jwt(self, token):
            raise jwt.PyJWKClientConnectionError("down")
    monkeypatch.setattr(auth, "_jwks_client", lambda url: Down())
    private, _ = _pair()
    with pytest.raises(ApiException) as e:
        auth.verify_token(_rs(private), make_settings(JWT_JWKS_URL=URL))
    assert e.value.status == 401


def test_the_service_needs_either_a_secret_or_a_jwks_address(monkeypatch):
    import pytest
    from pydantic import ValidationError
    from app.config.settings import Settings
    monkeypatch.delenv("JWT_SECRET", raising=False)
    monkeypatch.delenv("JWT_JWKS_URL", raising=False)
    monkeypatch.setenv("AI_CUSTOMER_HASH_KEY", "k" * 32)
    with pytest.raises(ValidationError):
        Settings(_env_file=None)
    monkeypatch.setenv("JWT_JWKS_URL", "http://backend:8080/.well-known/jwks.json")
    assert Settings(_env_file=None).jwt_jwks_url
