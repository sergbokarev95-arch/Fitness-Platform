"""Run interactively on the VPS as root, not in CI. Never commits or transmits credentials."""
import base64
import getpass
import hashlib
import os
import secrets
from urllib.parse import quote

def main():
    if os.geteuid()!=0:raise SystemExit("Run as root on the VPS.")
    path="/etc/trenday-owner.env"
    if os.path.lexists(path):raise SystemExit("Owner configuration exists; refuse overwrite. Rotate manually.")
    password=getpass.getpass("Owner password (16–128 characters): ")
    repeat=getpass.getpass("Repeat: ")
    if password!=repeat or not 16<=len(password)<=128:raise SystemExit("Invalid password or mismatch.")
    salt=secrets.token_bytes(16)
    hashed=hashlib.pbkdf2_hmac("sha256",password.encode(),salt,600000)
    secret=base64.b32encode(secrets.token_bytes(20)).decode("ascii")
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
    with os.fdopen(fd,"w") as out:
        out.write("TRENDAY_OWNER_PASSWORD_HASH="+salt.hex()+":"+hashed.hex()+"\n")
        out.write("TRENDAY_OWNER_TOTP_SECRET="+secret+"\n")
    print("Configuration created: "+path)
    print("Enroll privately in an authenticator, SHA1, six digits, 30 seconds.")
    print("Secret: "+secret)
    print("URI: otpauth://totp/"+quote("TrenDay:Owner")+"?secret="+secret+"&issuer=TrenDay&algorithm=SHA1&digits=6&period=30")
    print("Do not paste this secret or URI into chats, screenshots, logs or GitHub.")
    print("Install the systemd EnvironmentFile drop-in separately, then restart and verify.")

if __name__=="__main__":main()
