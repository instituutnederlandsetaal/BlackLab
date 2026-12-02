"use strict";

const { expect, request } = require("./chai");

describe('Chai HTTP setup', () => {
    it('supports callback requests and HTTP assertions', done => {
        request.execute((req, res) => {
            res.writeHead(200, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ url: req.url }));
        })
            .get('/test')
            .query({ api: 'test' })
            .end((err, res) => {
                if (err)
                    return done(err);
                try {
                    expect(res).to.have.status(200);
                    expect(res.body.url).to.equal('/test?api=test');
                    done();
                } catch (error) {
                    done(error);
                }
            });
    });

    it('supports promise requests and non-success responses', async () => {
        const res = await request.execute((req, response) => {
            response.writeHead(404);
            response.end();
        }).get('/missing');

        expect(res).to.have.status(404);
        expect(res.ok).to.be.false;
    });
});
