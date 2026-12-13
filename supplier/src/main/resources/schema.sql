CREATE TABLE IF NOT EXISTS equipment (
    sku VARCHAR(32) PRIMARY KEY, vendor VARCHAR(64), title VARCHAR(128),
    units INT, price INT
);
MERGE INTO equipment KEY(sku) VALUES
 ('RACK-1U', 'NordRack', 'Сервер 1U NVMe 4 ТБ', 8, 221500),
 ('SW-48', 'LinkLab', 'Коммутатор 48 × 10GbE', 4, 148900);
