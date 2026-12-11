"use strict";
const { expect, assert, request: httpRequest } = require("./chai");
const crypto = require('crypto')
const fs = require('fs')
const path = require('path')
const parseXmlString = require('xml2js').parseStringPromise;

const { sanitizeResponse, sanitizeBlsResponse, expectUnchanged} = require("./compare-responses");
const constants = require('./constants');

const TEST_DATA_ROOT = constants.TEST_DATA_ROOT;
const TEST_CONFIG = JSON.parse(fs.readFileSync(path.resolve(TEST_DATA_ROOT, 'index-test-config.json'),
        { encoding: 'utf-8' }));

const INPUT_FORMAT_PATH = path.resolve(TEST_DATA_ROOT, TEST_CONFIG['input-format']);
const DOC_TO_INDEX_PATH = path.resolve(TEST_DATA_ROOT, TEST_CONFIG['docs-to-index']);
const EXPECTED_INDEX_CONTENT_PATH = path.resolve(TEST_DATA_ROOT, TEST_CONFIG['expected-index']);
const EXPECTED_INDEX_METADATA_PATH = path.resolve(TEST_DATA_ROOT, TEST_CONFIG['expected-metadata']);

const READ_FILE_OPTS = { encoding: 'utf-8' };

function addDefaultHeaders(request) {
    request.auth(constants.BLACKLAB_USER, constants.BLACKLAB_PASSWORD)
    const allHeaders = {
        'X-Request-ID': crypto.randomBytes(8).toString('hex'),
    }

    for (let key in allHeaders) {
        request.set(key, allHeaders[key]);
    }
}

function createIndexName() {
    return "test-index-" + crypto.randomInt(10000).toString();
}

async function createInputFormat(name) {
    const formatFileName = name === undefined ? path.basename(INPUT_FORMAT_PATH) : `${name}.blf.yaml`;
    const request = httpRequest.execute(constants.SERVER_URL)
            .post('/input-formats')
            .query({ api: constants.TEST_API_VERSION })
            .set('Accept', 'application/json')
            .attach('data', fs.readFileSync(INPUT_FORMAT_PATH), formatFileName);
    addDefaultHeaders(request);
    return request;
}

async function createIndex(indexName, inputFormat) {
    const index_url = constants.BLACKLAB_USER + ":" + indexName
    inputFormat = inputFormat || TEST_CONFIG['input-format'].split('.')[0];
    const request = httpRequest.execute(constants.SERVER_URL)
            .post('/corpora')
            .query({
                'api': constants.TEST_API_VERSION,
                'name': index_url,
                'display': indexName,
                'format': constants.BLACKLAB_USER + ":" + inputFormat
            })
            .set('Accept', 'application/json')
    addDefaultHeaders(request);
    return request.send();
}

async function getIndexStatus(indexName) {
    const indexUrl = constants.BLACKLAB_USER + ":" + indexName
    const request = httpRequest.execute(constants.SERVER_URL)
            .get("/corpora/" + indexUrl + "/status")
            .query({ api: constants.TEST_API_VERSION })
            .set('Accept', 'application/json')
    addDefaultHeaders(request);
    return request.send();
}

async function addToIndex(indexName, payloadPath) {
    const indexUrl = constants.BLACKLAB_USER + ":" + indexName
    const request = httpRequest.execute(constants.SERVER_URL)
            .post('/corpora/' + indexUrl + '/docs')
            .query({ api: constants.TEST_API_VERSION })
            .set('Accept', 'application/json')
            .attach('data', fs.readFileSync(payloadPath), 'testdocs');
    addDefaultHeaders(request);
    return request;
}

async function getIndexContent(indexName) {
    const indexUrl = constants.BLACKLAB_USER + ":" + indexName;
    let request = httpRequest.execute(constants.SERVER_URL)
            .get("/corpora/" + indexUrl + "/docs")
            .query({ api: constants.TEST_API_VERSION })
            .set('Accept', 'application/json')
    addDefaultHeaders(request);
    return request.send();
}

function clearKeys(keys, data) {
    return sanitizeResponse(data, keys, (value, key) => {
        return key === 'displayName' && value === 'Starttag' ? '_relation' : value;

        // Is the value an array with a single string element that only contains whitespace?
        // If so, return an empty array. Otherwise, return unchanged
        //return Array.isArray(v) && v.length === 1 && typeof v[0] === "string" && v[0].trim() === "" ? [] : v;
    }, (key) => {
        // starttag annotation has been renamed to _relation in integrated index format
        return key === 'starttag' ? '_relation' : key;
    });
}

async function getIndexMetadata(indexName) {
    const indexUrl = constants.BLACKLAB_USER + ":" + indexName
    const request = httpRequest.execute(constants.SERVER_URL)
            .get("/corpora/" + indexUrl + "/")
            .query({ api: constants.TEST_API_VERSION })
            .set('Accept', 'application/json')
    addDefaultHeaders(request);
    return request.send();
}

async function xmlToJson(xml) {
    return parseXmlString(xml, null);
}

function queryIndex(indexName, pattern, filters, format = 'application/json') {
    const indexUrl = constants.BLACKLAB_USER + ":" + indexName + "/hits";
    const respFormat = format === "" ? "application/json" : format;
    const request = httpRequest.execute(constants.SERVER_URL)
            .post("/corpora/" + indexUrl + "/")
            .query({ api: constants.TEST_API_VERSION })
            .buffer()
            .set('Accept', respFormat)
    if (filters !== "") {
        request.query({"patt": pattern, "filter": filters})
    } else {
        request.query({"patt": pattern})
    }
    addDefaultHeaders(request);
    request.parse((res, callback) => {
        res.text = '';
        res.on('data', (chk) => {
            res.text += chk;
        });
        res.on('end', () => callback(null, res.text));
    });
    return request.send()
}

if (process.env.SKIP_INDEXING_TESTS !== 'true') { // not all targets implement these functions

    describe('Indexing tests', () => {
        it('create an index with non-existent format', async () => {
            const indexName = createIndexName();
            const createRes = await createIndex(indexName, 'non-existent-format');
            assert.isFalse(createRes.ok, 'Create with non-existent format should fail');
            assert.equal(createRes.body.error.code, 'FORMAT_NOT_FOUND', 'Error code should be NOT_FOUND');
            const resGetIndex = await getIndexStatus(indexName);
            assert.isFalse(resGetIndex.ok, 'Index should not exist after failed create');
        });
        it('create a new index', async () => {
            const indexName = createIndexName();
            const respFormat = await createInputFormat();
            assert.isTrue(respFormat.ok, 'Error creating input format');

            const createRes = await createIndex(indexName);
            assert.isTrue(createRes.ok, 'Error creating index');

            const resGetIndex = await getIndexStatus(indexName);
            assert.isTrue(resGetIndex.ok, 'Error getting index status');
        });
        it('adds to index', async () => {

            const indexName = createIndexName();
            const req = await createInputFormat();
            assert.isTrue(req.ok, 'Error creating input format');

            const createRes = await createIndex(indexName);
            assert.isTrue(createRes.ok, 'Error creating index');

            const addReq = await addToIndex(indexName, DOC_TO_INDEX_PATH);
            assert.equal(200, addReq.status, `Received code ${addReq.status} adding to index`);
            assert.isTrue(addReq.ok, 'Error adding to index');

            const indexContents = await getIndexContent(indexName);
            assert.isTrue(indexContents.ok, 'Error getting index contents');

            const body = indexContents.body;
            const expectedContent = JSON.parse(fs.readFileSync(EXPECTED_INDEX_CONTENT_PATH, READ_FILE_OPTS));

            const keys = ['summary', 'searchTime'];
            expect(clearKeys(keys, body)).to.be.deep.equal(clearKeys(keys, expectedContent));
        }).timeout(3000); // allow a little more time for slower servers

        it('get index metadata', async () => {
            const indexName = createIndexName();
            const req = await createInputFormat();
            assert.isTrue(req.ok, 'Error creating input format');

            let createRes = await createIndex(indexName);
            assert.isTrue(createRes.ok, 'Error creating index');

            let addReq = await addToIndex(indexName, DOC_TO_INDEX_PATH);
            assert.equal(200, addReq.status, `Received code ${addReq.status} adding to index`);
            assert.isTrue(addReq.ok, 'Error adding to index');

            const indexMetadata = await getIndexMetadata(indexName);
            const body = indexMetadata.body;
            assert.isTrue(indexMetadata.ok, 'Error getting index metadata');

            const expectedMetadata = JSON.parse(fs.readFileSync(EXPECTED_INDEX_METADATA_PATH, READ_FILE_OPTS));

            const keys = ['corpusName', 'versionInfo', 'documentFormat']
            expect(clearKeys(keys, body)).to.be.deep.equal(clearKeys(keys, expectedMetadata));
        });

        it('query from config', async () => {
            const indexName = createIndexName();
            const req = await createInputFormat();
            assert.isTrue(req.ok, 'Error creating input format');

            let createRes = await createIndex(indexName);
            assert.isTrue(createRes.ok, 'Error creating index');

            let addReq = await addToIndex(indexName, DOC_TO_INDEX_PATH);
            assert.equal(200, addReq.status, `Received code ${addReq.status} adding to index`);
            assert.isTrue(addReq.ok, 'Error adding to index');

            const queriesTest = TEST_CONFIG['queries'];
            for (let [testName, testCase] of Object.entries(queriesTest)) {
                const filterTerms = testCase['filters'];
                const queryInd = await queryIndex(indexName, '"120"', filterTerms, "application/xml")
                assert.isTrue(queryInd.ok, 'Error querying index');
                const body = await xmlToJson(queryInd.body);

                const key = 'summary';
                if (testCase['expected'] === null) {
                    const results = clearKeys(key, body['blacklabResponse']);
                    expect(results['hits']).to.be.empty;
                } else {
                    const expectedOutput = await xmlToJson(fs.readFileSync(path.resolve(TEST_DATA_ROOT, testCase['expected'])));
                    expect(clearKeys(key, body['blacklabResponse'])).to.be.deep.equal(clearKeys(key, expectedOutput['blacklabResponse']));
                }
            }
        });

        it('create and delete', async () => {
            const indexName = createIndexName();
            const formatName = 'to-be-deleted';
            const req = await createInputFormat(formatName);
            expectUnchanged('test', 'indices', 'create-delete-create-format', req.body);
            assert.isTrue(req.ok, 'Error creating input format');

            const createRes = await createIndex(indexName, formatName);
            expectUnchanged('test', 'indices', 'create-delete-create-index', createRes.body);
            assert.isTrue(createRes.ok, 'Error creating index');

            const addReq = await addToIndex(indexName, DOC_TO_INDEX_PATH);
            assert.equal(200, addReq.status, `Received code ${addReq.status} adding to index`);
            expectUnchanged('test', 'indices', 'create-delete-add-to-index', addReq.body);
            assert.isTrue(addReq.ok, 'Error adding to index');

            const corpusInputFormatReq = httpRequest.execute(constants.SERVER_URL)
                .get('/corpora/' + constants.BLACKLAB_USER + ":" + indexName + '/input-format')
                .query({ api: constants.TEST_API_VERSION })
                .set('Accept', 'application/json');
            addDefaultHeaders(corpusInputFormatReq);
            const corpusInputFormatRes = await corpusInputFormatReq.send();
            console.log("Corpus input format response body:", corpusInputFormatRes.body);
            assert.isTrue(corpusInputFormatRes.ok, 'Error getting corpus input format');
            assert.equal(corpusInputFormatRes.body.configFile, fs.readFileSync(INPUT_FORMAT_PATH, READ_FILE_OPTS), "Corpus format doesn't equal format file on disk");

            const corpusInputFormatXsltReq = httpRequest.execute(constants.SERVER_URL)
                .get('/corpora/' + constants.BLACKLAB_USER + ":" + indexName + '/input-format/xslt')
                .query({ api: constants.TEST_API_VERSION })
                .buffer()
                .parse((res, callback) => {
                    res.setEncoding('utf8');
                    let text = '';
                    res.on('data', chunk => { text += chunk; });
                    res.on('end', () => callback(null, text));
                })
                .set('Accept', 'application/xml');
            addDefaultHeaders(corpusInputFormatXsltReq);
            const corpusInputFormatXsltRes = await corpusInputFormatXsltReq.send();
            assert.isTrue(corpusInputFormatXsltRes.ok, 'Error getting corpus input format XSLT');
            assert.include(corpusInputFormatXsltRes.body, '<xsl:stylesheet', "Response doesn't look like an XSLT stylesheet");

            const deleteReq = httpRequest.execute(constants.SERVER_URL)
                .delete('/corpora/' + constants.BLACKLAB_USER + ":" + indexName)
                .query({ api: constants.TEST_API_VERSION })
                .set('Accept', 'application/json');
            addDefaultHeaders(deleteReq);
            const deleteRes = await deleteReq.send();
            expectUnchanged('test', 'indices', 'create-delete-delete-index', deleteRes.body);
            assert.isTrue(deleteRes.ok, 'Error deleting index');

            const deleteInputFormatReq = httpRequest.execute(constants.SERVER_URL)
                .delete('/input-formats/' + constants.BLACKLAB_USER + ":" + formatName)
                .query({ api: constants.TEST_API_VERSION })
                .set('Accept', 'application/json');
            addDefaultHeaders(deleteInputFormatReq);
            const deleteInputFormatRes = await deleteInputFormatReq.send();
            expectUnchanged('test', 'indices', 'create-delete-delete-format', deleteInputFormatRes.body);
            assert.isTrue(deleteInputFormatRes.ok, 'Error deleting input format');
        });
    });
}
